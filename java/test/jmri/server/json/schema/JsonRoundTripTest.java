package jmri.server.json.schema;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import jmri.*;
import jmri.implementation.VirtualSignalHead;
import jmri.jmrit.audio.DefaultAudioManager;
import jmri.jmrit.consisttool.ConsistPreferencesManager;
import jmri.jmrit.consisttool.TestConsistManager;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.logix.OBlockManager;
import jmri.jmrit.operations.locations.Location;
import jmri.jmrit.operations.locations.LocationManager;
import jmri.jmrit.operations.locations.Track;
import jmri.jmrit.operations.rollingstock.cars.KernelManager;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterConfigManager;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.jmrix.loconet.LocoNetInterfaceScaffold;
import jmri.jmrix.loconet.LocoNetSystemConnectionMemo;
import jmri.jmrix.loconet.SlotManager;
import jmri.profile.NullProfile;
import jmri.profile.ProfileManager;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonHttpService;
import jmri.server.json.JsonRequest;
import jmri.server.json.JsonTestServiceFactory;
import jmri.server.json.audioicon.JsonAudioIconServiceFactory;
import jmri.server.json.logixngicon.JsonLogixNGIconServiceFactory;
import jmri.server.json.message.JsonMessage;
import jmri.server.json.panel.JsonPanelServiceFactory;
import jmri.server.json.throttle.JsonThrottle;
import jmri.util.JUnitOperationsUtil;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * GET every JSON message type and check the result against the schemas, so that
 * a property that is added to a service and not to its schemas is found.
 */
public class JsonRoundTripTest {

    /** The types this test does not GET, and why. */
    private static final Map<String, String> NOT_TESTED = Map.ofEntries(
            Map.entry(JsonTestServiceFactory.TEST, "test fixture with an empty schema"),
            // messages that control the connection or the session
            Map.entry(JSON.HELLO, "control message"),
            Map.entry(JSON.GOODBYE, "control message"),
            Map.entry(JSON.LOCALE, "control message"),
            Map.entry(JSON.PING, "control message"),
            Map.entry(JSON.PONG, "control message"),
            Map.entry(JSON.LIST, "control message"),
            Map.entry(JsonException.ERROR, "control message"),
            Map.entry(JSON.SESSION_LOGIN, "control message"),
            Map.entry(JSON.SESSION_LOGOUT, "control message"),
            Map.entry(JSON.SESSION_CHANGE_PASSWORD, "control message"),
            // types with no GET
            Map.entry(JSON.JSON, "the message envelope, not a type of data"),
            Map.entry(JSON.SCHEMA, "the data is a JSON schema"),
            Map.entry(JsonThrottle.THROTTLE, "only sent over a socket"),
            Map.entry(JsonMessage.CLIENT, "only sent over a socket"),
            Map.entry(JsonMessage.MESSAGE, "only sent over a socket"),
            Map.entry(JsonPanelServiceFactory.PANEL_DISPLAY_OPTIONS, "only sent over a socket"),
            Map.entry(JsonLogixNGIconServiceFactory.LOGIXNG_ICON, "only has a POST"),
            // types that JsonUtilHttpServiceTest tests
            Map.entry(JSON.PANEL, "needs a display"),
            Map.entry(JSON.PANELS, "needs a display"),
            Map.entry(JSON.NETWORK_SERVICE, "needs a published service"),
            Map.entry(JSON.NETWORK_SERVICES, "needs a published service"),
            Map.entry(JSON.CONFIG_PROFILE, "needs a profile in the list of profiles"),
            Map.entry(JSON.CONFIG_PROFILES, "needs a profile in the list of profiles"));

    /** The types with server data that is not a valid message from a client, and why. */
    private static final Map<String, String> NOT_CLIENT_DATA = Map.of(
            JSON.RESTART, "a command from a client",
            JSON.TYPE, "a client only sends the name to look up",
            JSON.VERSION, "a client sends no data");

    /** What to do about each kind of problem, for the failure message. */
    private static final String HOW_TO_FIX = "\n\nHow to fix:"
            + "\n- no data: create an object of the type in setUp(), or add the type and a reason to NOT_TESTED."
            + "\n- server schema: the service sends data that <type>-server.json does not describe."
            + " Correct the schema or the service."
            + "\n- client schema: a client must be able to send back what it got from the server."
            + " Correct <type>-client.json, and mark a property that the service ignores as readOnly."
            + " If a client never sends this data, add the type and a reason to NOT_CLIENT_DATA."
            + "\n- message: json-server.json does not describe the message around the data.";

    private static final String AUDIO_FACTORY_PROPERTY = "jmri.jmrit.audio.DefaultAudioManager.implementation";

    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonRequest request = new JsonRequest(Locale.ENGLISH, JSON.V5, JSON.GET, 0);
    private String oldAudioFactory;
    private AudioManager audioManager;
    private LocoNetInterfaceScaffold loconet;
    private SlotManager slotManager;

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        JUnitUtil.resetNodeIdentity();
        JUnitUtil.resetProfileManager(new NullProfile("JsonRoundTripTest", "12345678", folder));
        JUnitUtil.initConfigureManager();
        JUnitUtil.initConnectionConfigManager();
        JUnitUtil.initRosterConfigManager();
        InstanceManager.getDefault(RosterConfigManager.class).setRoster(ProfileManager.getDefault().getActiveProfile(),
                new Roster("java/test/jmri/server/json/roster/data/roster.xml"));
        JUnitUtil.initDebugPowerManager();
        setUpNamedBeans();
        InstanceManager.getDefault(TrainRecordManager.class).newRecord("Express");
        InstanceManager.setDefault(ConsistPreferencesManager.class, new ConsistPreferencesManager());
        InstanceManager.setDefault(ConsistManager.class, new TestConsistManager());
        InstanceManager.getDefault(ConsistManager.class).getConsist(new DccLocoAddress(3, false))
                .add(new DccLocoAddress(1234, true), true);
        JUnitOperationsUtil.setupOperationsTests();
        JUnitOperationsUtil.initOperationsData();
        InstanceManager.getDefault(KernelManager.class).newKernel("Kernel");
        InstanceManager.getDefault(LocationManager.class).getList().get(0).addTrack("Spur", Track.SPUR);
        loconet = new LocoNetInterfaceScaffold();
        slotManager = new SlotManager(loconet);
        new LocoNetSystemConnectionMemo(loconet, slotManager).register();
    }

    private void setUpNamedBeans() throws Exception {
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalLightManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initReporterManager();
        JUnitUtil.initMemoryManager();
        JUnitUtil.initIdTagManager();
        JUnitUtil.initRouteManager();
        JUnitUtil.initLayoutBlockManager();
        JUnitUtil.initInternalSignalHeadManager();
        JUnitUtil.initDefaultSignalMastManager();

        InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        InstanceManager.getDefault(LightManager.class).provideLight("IL1");
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS1").setProperty("text", "value");
        InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1");
        IdTag tag = InstanceManager.getDefault(IdTagManager.class).provideIdTag("ID1");
        InstanceManager.getDefault(MemoryManager.class).provideMemory("IM1").setValue(tag);
        InstanceManager.getDefault(RouteManager.class).provideRoute("IO1", null);
        InstanceManager.getDefault(BlockManager.class).provideBlock("IB1").setSensor("IS1");
        InstanceManager.getDefault(LayoutBlockManager.class).createNewLayoutBlock();
        InstanceManager.getDefault(OBlockManager.class).provideOBlock("OB1");
        InstanceManager.getDefault(SignalHeadManager.class).register(new VirtualSignalHead("IH1"));
        InstanceManager.getDefault(SignalMastManager.class).provideSignalMast("IF$shsm:basic:one-searchlight:IH1");

        // use the Null sound system so the test behaves the same with or without a sound card
        oldAudioFactory = System.setProperty(AUDIO_FACTORY_PROPERTY, "jmri.jmrit.audio.NullAudioFactory");
        audioManager = new DefaultAudioManager(InstanceManager.getDefault(InternalSystemConnectionMemo.class));
        InstanceManager.setDefault(AudioManager.class, audioManager);
        audioManager.init();
        audioManager.newAudio("IAS1", null);
    }

    @AfterEach
    public void tearDown() {
        slotManager.dispose();
        loconet.dispose();
        audioManager.cleanup();
        if (oldAudioFactory == null) {
            System.clearProperty(AUDIO_FACTORY_PROPERTY);
        } else {
            System.setProperty(AUDIO_FACTORY_PROPERTY, oldAudioFactory);
        }
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

    /**
     * What the server sends for every type matches the server schema, and is a
     * valid message from a client unless {@link #NOT_CLIENT_DATA} says why not.
     * A new type needs an object in {@link #setUp}, or a reason in
     * {@link #NOT_TESTED}.
     */
    @Test
    public void testEveryTypeMatchesItsSchemas() {
        JsonSchemaServiceCache cache = InstanceManager.getDefault(JsonSchemaServiceCache.class);
        Set<String> types = new TreeSet<>(cache.getTypes(JSON.V5));
        NOT_TESTED.keySet().forEach(type -> assertTrue(types.contains(type), type + " is a type"));
        types.removeAll(NOT_TESTED.keySet());
        // collect the problems, to report every type that does not match
        Map<String, String> problems = new TreeMap<>();
        for (String type : types) {
            for (JsonHttpService service : cache.getServices(type, JSON.V5)) {
                try {
                    JsonNode result = get(service, type);
                    if (result.isEmpty()) {
                        problems.put(type + " (no data)", "GET returned nothing");
                    }
                    for (JsonNode message : result.isArray() ? result : List.of(result)) {
                        check(cache, message, problems);
                    }
                } catch (JsonException ex) {
                    problems.put(type + " (no data)", "GET failed: " + ex.getMessage());
                }
            }
        }
        if (!problems.isEmpty()) {
            StringBuilder message = new StringBuilder("JSON types that do not match their schemas:");
            problems.forEach((key, problem) -> message.append("\n- ").append(key).append(": ").append(problem));
            fail(message.append(HOW_TO_FIX).toString());
        }
    }

    private JsonNode get(JsonHttpService service, String type) throws JsonException {
        switch (type) {
            case JSON.TRACK:
                // a track has no list, and is found by its location
                Location location = InstanceManager.getDefault(LocationManager.class).getList().get(0);
                Track track = location.getTracksList().get(0);
                return service.doGet(type, track.getId(),
                        mapper.createObjectNode().put(JSON.LOCATION, location.getId()), request);
            case JsonAudioIconServiceFactory.AUDIO_ICON:
                return service.doGet(type, "1", mapper.createObjectNode(), request);
            default:
                return service.doGetList(type, mapper.createObjectNode(), request);
        }
    }

    private void check(JsonSchemaServiceCache cache, JsonNode message, Map<String, String> problems)
            throws JsonException {
        // the type of the message, since a list of rollingStock has cars and engines
        String type = message.path(JSON.TYPE).asText();
        addProblems(cache.getServerSchema(JSON.JSON, request), message, type + " (message)", problems);
        JsonNode data = message.path(JSON.DATA);
        addProblems(cache.getServerSchema(type, request), data, type + " (server schema)", problems);
        if (NOT_CLIENT_DATA.containsKey(type)) {
            if (cache.getClientSchema(type, request).validate(data).isEmpty()) {
                problems.put(type + " (client schema)", "is valid now, so remove the type from NOT_CLIENT_DATA");
            }
            return;
        }
        addProblems(cache.getClientSchema(type, request), data, type + " (client schema)", problems);
    }

    private static void addProblems(JsonSchema schema, JsonNode node, String key,
            Map<String, String> problems) {
        schema.validate(node).forEach(error -> problems.putIfAbsent(key, error.getMessage()));
    }

}
