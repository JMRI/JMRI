package jmri.server.json.consist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.Locale;

import jmri.ConsistManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.jmrit.consisttool.ConsistPreferencesManager;
import jmri.jmrit.consisttool.TestConsistManager;
import jmri.jmrit.roster.Roster;
import jmri.profile.NullProfile;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonMockConnection;
import jmri.server.json.JsonRequest;
import jmri.server.json.JsonServerPreferences;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

public class JsonConsistSocketServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final DccLocoAddress address = new DccLocoAddress(3, false);
    private ConsistManager manager;
    private JsonMockConnection connection;
    private JsonConsistSocketService service;

    @Test
    public void testGetDoesNotChangeConsist() throws IOException, JmriException, JsonException {
        manager.getConsist(address).setConsistID("Freight");
        ObjectNode data = mapper.createObjectNode().put(JSON.ADDRESS, 3).put(JSON.NAME, "Passenger");
        service.onMessage(JsonConsist.CONSIST, data, request(JSON.GET));
        assertEquals("Freight", connection.getMessage().path(JSON.DATA).path(JSON.NAME).asText());
        assertEquals("Freight", manager.getConsist(address).getConsistID());
    }

    @Test
    public void testGetLongAddress() throws IOException, JmriException, JsonException {
        manager.getConsist(new DccLocoAddress(1234, true));
        ObjectNode data = mapper.createObjectNode().put(JSON.ADDRESS, 1234).put(JSON.IS_LONG_ADDRESS, true);
        service.onMessage(JsonConsist.CONSIST, data, request(JSON.GET));
        assertTrue(connection.getMessage().path(JSON.DATA).path(JSON.IS_LONG_ADDRESS).asBoolean());
    }

    @Test
    public void testGetUnknownConsist() {
        ObjectNode data = mapper.createObjectNode().put(JSON.ADDRESS, 3);
        JsonException ex = assertThrows(JsonException.class,
                () -> service.onMessage(JsonConsist.CONSIST, data, request(JSON.GET)));
        assertEquals(404, ex.getCode());
        assertFalse(manager.getConsistList().contains(address), "GET does not make a consist");
    }

    @Test
    public void testPostChangesConsist() throws IOException, JmriException, JsonException {
        manager.getConsist(address).setConsistID("Freight");
        ObjectNode data = mapper.createObjectNode().put(JSON.ADDRESS, 3).put(JSON.NAME, "Passenger");
        service.onMessage(JsonConsist.CONSIST, data, request(JSON.POST));
        assertEquals("Passenger", connection.getMessage().path(JSON.DATA).path(JSON.NAME).asText());
        assertEquals("Passenger", manager.getConsist(address).getConsistID());
    }

    @Test
    public void testDeleteRemovesConsist() throws IOException, JmriException, JsonException {
        manager.getConsist(address);
        ObjectNode data = mapper.createObjectNode().put(JSON.ADDRESS, 3);
        service.onMessage(JsonConsist.CONSIST, data, request(JSON.GET));
        service.onMessage(JsonConsist.CONSIST, data, request(JSON.DELETE));
        assertFalse(manager.getConsistList().contains(address), "DELETE removes the consist");
        service.onClose();
        assertFalse(manager.getConsistList().contains(address), "closing does not make the consist again");
    }

    private JsonRequest request(String method) {
        return new JsonRequest(Locale.ENGLISH, JSON.V5, method, 42);
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        Roster.getDefault().setRosterLocation("");
        InstanceManager.setDefault(ConsistPreferencesManager.class, new ConsistPreferencesManager());
        manager = new TestConsistManager();
        InstanceManager.setDefault(ConsistManager.class, manager);
        InstanceManager.getDefault(JsonServerPreferences.class).setValidateServerMessages(true);
        connection = new JsonMockConnection((DataOutputStream) null);
        service = new JsonConsistSocketService(connection);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
