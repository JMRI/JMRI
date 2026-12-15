package jmri.server.json;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import jmri.*;
import jmri.implementation.VirtualSignalHead;
import jmri.jmrit.audio.DefaultAudioManager;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.logix.OBlockManager;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.server.json.audio.JsonAudio;
import jmri.server.json.audio.JsonAudioHttpService;
import jmri.server.json.block.JsonBlock;
import jmri.server.json.block.JsonBlockHttpService;
import jmri.server.json.idtag.JsonIdTag;
import jmri.server.json.idtag.JsonIdTagHttpService;
import jmri.server.json.layoutblock.JsonLayoutBlock;
import jmri.server.json.layoutblock.JsonLayoutBlockHttpService;
import jmri.server.json.light.JsonLight;
import jmri.server.json.light.JsonLightHttpService;
import jmri.server.json.memory.JsonMemory;
import jmri.server.json.memory.JsonMemoryHttpService;
import jmri.server.json.oblock.JsonOblock;
import jmri.server.json.oblock.JsonOblockHttpService;
import jmri.server.json.reporter.JsonReporter;
import jmri.server.json.reporter.JsonReporterHttpService;
import jmri.server.json.route.JsonRouteHttpService;
import jmri.server.json.route.JsonRouteServiceFactory;
import jmri.server.json.sensor.JsonSensor;
import jmri.server.json.sensor.JsonSensorHttpService;
import jmri.server.json.signalhead.JsonSignalHead;
import jmri.server.json.signalhead.JsonSignalHeadHttpService;
import jmri.server.json.signalmast.JsonSignalMast;
import jmri.server.json.signalmast.JsonSignalMastHttpService;
import jmri.server.json.turnout.JsonTurnout;
import jmri.server.json.turnout.JsonTurnoutHttpService;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Test handling of null, or non-existent Named Beans. Testing of existent, or
 * non-null Named Beans is covered elsewhere.
 *
 * @author Randall Wood Copyright 2018
 */
public class JsonNamedBeanHttpServiceTest extends JsonNamedBeanHttpServiceTestBase<Turnout, JsonNamedBeanHttpService<Turnout>> {

    private static final String AUDIO_FACTORY_PROPERTY = "jmri.jmrit.audio.DefaultAudioManager.implementation";

    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        service = new JsonTurnoutHttpService(mapper);
        JUnitUtil.initInternalTurnoutManager();
    }

    @AfterEach
    @Override
    public void tearDown() throws Exception {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        super.tearDown();
    }

    /**
     * Test of doGet method, of class JsonNamedBeanHttpService with
     * invalid NamedBean types. Uses a JsonTurnoutHttpService since the
     * JsonNamedBeanHttpService is abstract. This only tests the error
     * cases since subclasses test successful cases.
     *
     * @throws java.lang.Exception on unexpected exceptions
     */
    @Test
    @Override
    public void testDoGet() throws Exception {
        String name = "non-existant";
        String type = "non-existant";

        JsonException ex = assertThrows( JsonException.class,
            () -> service.doGet(type, name, service.getObjectMapper().createObjectNode(),
                new JsonRequest(locale, JSON.V5, JSON.GET, 42)));

        this.validate(ex.getJsonMessage());
        assertEquals( 500, ex.getCode(), "Error code is HTTP \"internal error\"");
        assertEquals( "There was an error; see the JMRI application logs for details.", ex.getLocalizedMessage(),
            "Error message is HTTP \"not found\"");
        assertEquals( 42, ex.getId(), "Message Id");
    }

    /**
     * Test of getNamedBean method, of class JsonNamedBeanHttpService with
     * invalid NamedBean types. Uses a JsonTurnoutHttpService since the
     * JsonNamedBeanHttpService is abstract.
     *
     * @throws java.lang.Exception on unexpected exceptions
     */
    @Test
    @Override
    public void testGetNamedBean() throws Exception {
        String name = "non-existant";
        String type = "non-existant";
        JsonException ex = assertThrows( JsonException.class,
            () -> service.getNamedBean(bean, name, type, new JsonRequest(locale, JSON.V5, JSON.GET, 0)));

        this.validate(ex.getJsonMessage());
        assertEquals( 404, ex.getCode(), "Error code is HTTP \"not found\"");
        assertEquals( "Object type non-existant named \"non-existant\" not found.", ex.getLocalizedMessage(),
            "Error message is HTTP \"not found\"");
        assertEquals( 0, ex.getId(), "Message Id");
    }

    /**
     * Test of getNamedBean method, of class JsonNamedBeanHttpService with a
     * turnout with some property values. Uses a JsonTurnoutHttpService since
     * the JsonNamedBeanHttpService is abstract.
     *
     * @throws JsonException on unexpected JsonException
     */
    @Test
    @SuppressWarnings("deprecation")
    public void testGetNamedBeanWithProperties() throws JsonException {
        String name = "IT1";
        // retain turnout as NamedBean to ensure only "generic" NamedBean
        // methods are used
        bean = InstanceManager.getDefault(TurnoutManager.class).provide(name);
        bean.setUserName("Turnout 1");
        bean.setComment("Turnout Comment");
        bean.setProperty("foo", "bar");
        bean.setProperty("bar", null);
        JsonNode root = service.getNamedBean(bean, name, JsonTurnout.TURNOUT, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        JsonNode data = root.path(JSON.DATA);
        assertEquals( bean.getSystemName(), data.path(JSON.NAME).asText(), "Correct system name");
        assertEquals( bean.getUserName(), data.path(JSON.USERNAME).asText(), "Correct user name");
        assertEquals( bean.getComment(), data.path(JSON.COMMENT).asText(), "Correct comment");
        assertTrue( data.path(JSON.PROPERTIES).isArray(), "Has properties");
        assertEquals( 2, data.path(JSON.PROPERTIES).size(), "Has 2 properties");
        assertEquals( 42, root.path(JSON.ID).asInt(), "Message ID");
        data.path(JSON.PROPERTIES).fields().forEachRemaining((property) ->{
            switch (property.getKey()) {
                case "foo":
                    assertEquals( "bar", property.getValue().asText(), "Foo value");
                    break;
                case "bar":
                    assertNull( property.getValue(), "Bar is null");
                    break;
                default:
                    fail("Unexpected property present.");
            }
        });
    }

    /**
     * Test of postNamedBean method, of class JsonNamedBeanHttpService with
     * invalid NamedBean types. Uses a JsonTurnoutHttpService since the
     * JsonNamedBeanHttpService is abstract.
     *
     * @throws java.lang.Exception on unexpected exceptions
     */
    @Test
    @Override
    public void testPostNamedBean() throws Exception {
        String name = "non-existant";
        String type = "non-existant";
        JsonException ex = assertThrows( JsonException.class,
            () -> service.postNamedBean(bean, this.mapper.createObjectNode(), name, type,
                new JsonRequest(locale, JSON.V5, JSON.POST, 42)));
        this.validate(ex.getJsonMessage());
        assertEquals( 404, ex.getCode(), "Error code is HTTP \"not found\"");
        assertEquals( "Object type non-existant named \"non-existant\" not found.",
            ex.getLocalizedMessage(), "Error message is HTTP \"not found\"");
        assertEquals( 42, ex.getId(), "Message Id");
    }

    @Test
    @Override
    public void testDoDelete() {
        JsonException ex = assertThrows( JsonException.class,
            () -> service.doDelete(service.getType(), "non-existant", NullNode.getInstance(),
                new JsonRequest(locale, JSON.V5, JSON.DELETE, 42)));
        assertEquals( 404, ex.getCode(), "Code is HTTP NOT FOUND");
        assertEquals( "Object type turnout named \"non-existant\" not found.",
            ex.getLocalizedMessage(), "Error message is HTTP \"not found\"");
        assertEquals( 42, ex.getId(), "ID is 42");
    }

    /**
     * What the server sends for a NamedBean is a valid message from a client.
     * The properties that the client schema marks as read only are ignored,
     * whatever their value. The other properties set what they always set: the
     * reporter of an idTag is a new sighting, and the state of a route that is
     * active sets the route again.
     */
    @Test
    public void testReadOnlyPropertiesAreIgnored() throws Exception {
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalLightManager();
        JUnitUtil.initReporterManager();
        JUnitUtil.initMemoryManager();
        JUnitUtil.initIdTagManager();
        JUnitUtil.initRouteManager();
        JUnitUtil.initLayoutBlockManager();
        JUnitUtil.initInternalSignalHeadManager();
        JUnitUtil.initDefaultSignalMastManager();

        checkReadOnly(new JsonBlockHttpService(mapper), JsonBlock.BLOCK,
                InstanceManager.getDefault(BlockManager.class).provideBlock("IB1"));
        checkReadOnly(new JsonIdTagHttpService(mapper), JsonIdTag.IDTAG,
                InstanceManager.getDefault(IdTagManager.class).provideIdTag("ID1"));
        checkReadOnly(new JsonLayoutBlockHttpService(mapper), JsonLayoutBlock.LAYOUTBLOCK,
                InstanceManager.getDefault(LayoutBlockManager.class).createNewLayoutBlock());
        checkReadOnly(new JsonLightHttpService(mapper), JsonLight.LIGHT,
                InstanceManager.getDefault(LightManager.class).provideLight("IL1"));
        checkReadOnly(new JsonMemoryHttpService(mapper), JsonMemory.MEMORY,
                InstanceManager.getDefault(MemoryManager.class).provideMemory("IM1"));
        checkReadOnly(new JsonOblockHttpService(mapper), JsonOblock.OBLOCK,
                InstanceManager.getDefault(OBlockManager.class).provideOBlock("OB1"));
        checkReadOnly(new JsonReporterHttpService(mapper), JsonReporter.REPORTER,
                InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1"));
        checkReadOnly(new JsonRouteHttpService(mapper), JsonRouteServiceFactory.ROUTE,
                InstanceManager.getDefault(RouteManager.class).provideRoute("IO1", null));
        checkReadOnly(new JsonSensorHttpService(mapper), JsonSensor.SENSOR,
                InstanceManager.getDefault(SensorManager.class).provideSensor("IS1"));
        checkReadOnly(new JsonTurnoutHttpService(mapper), JsonTurnout.TURNOUT,
                InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1"));

        SignalHead head = new VirtualSignalHead("IH1");
        InstanceManager.getDefault(SignalHeadManager.class).register(head);
        checkReadOnly(new JsonSignalHeadHttpService(mapper), JsonSignalHead.SIGNAL_HEAD, head);
        SignalMast mast = InstanceManager.getDefault(SignalMastManager.class)
                .provideSignalMast("IF$shsm:basic:one-searchlight:IH1");
        mast.setAspect("Clear");
        checkReadOnly(new JsonSignalMastHttpService(mapper), JsonSignalMast.SIGNAL_MAST, mast);

        // use the Null sound system so the test behaves the same with or without a sound card
        String oldFactory = System.setProperty(AUDIO_FACTORY_PROPERTY, "jmri.jmrit.audio.NullAudioFactory");
        AudioManager audioManager = new DefaultAudioManager(InstanceManager.getDefault(InternalSystemConnectionMemo.class));
        try {
            InstanceManager.setDefault(AudioManager.class, audioManager);
            audioManager.init();
            checkReadOnly(new JsonAudioHttpService(mapper), JsonAudio.AUDIO, audioManager.newAudio("IAS1", null));
        } finally {
            audioManager.cleanup();
            if (oldFactory == null) {
                System.clearProperty(AUDIO_FACTORY_PROPERTY);
            } else {
                System.setProperty(AUDIO_FACTORY_PROPERTY, oldFactory);
            }
        }
    }

    private void checkReadOnly(JsonHttpService beanService, String type, NamedBean namedBean) throws JsonException {
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 42);
        String name = namedBean.getSystemName();
        namedBean.setProperty("text", "value");
        namedBean.setProperty("empty", null);
        ObjectNode before = beanService.doGet(type, name, NullNode.getInstance(), request).path(JSON.DATA).deepCopy();

        validateData(type, before, false);
        beanService.doPost(type, name, before, request);
        assertEquals(before, beanService.doGet(type, name, NullNode.getInstance(), request).path(JSON.DATA), type);

        ObjectNode noUserName = before.deepCopy().putNull(JSON.USERNAME);
        validateData(type, noUserName, false);
        beanService.doPost(type, name, noUserName, request);
        assertEquals(before, beanService.doGet(type, name, NullNode.getInstance(), request).path(JSON.DATA),
                type + " with a null user name");

        JsonNode properties = beanService.doSchema(type, false, request).path(JSON.DATA).path(JSON.SCHEMA)
                .path("properties");
        assertTrue(properties.path(JSON.PROPERTIES).path("readOnly").asBoolean(), type + " properties are read only");
        Iterable<String> names = properties::fieldNames;
        for (String property : names) {
            if (properties.path(property).path("readOnly").asBoolean()) {
                ObjectNode data = before.deepCopy().put(property, "ignored by the service");
                beanService.doPost(type, name, data, request);
                assertEquals(before, beanService.doGet(type, name, NullNode.getInstance(), request).path(JSON.DATA),
                        type + " " + property + " is read only");
            }
        }
    }
}
