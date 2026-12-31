package jmri.server.json.consist;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

import jmri.Consist;
import jmri.ConsistManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.jmrit.consisttool.ConsistPreferencesManager;
import jmri.jmrit.consisttool.TestConsistManager;
import jmri.jmrit.roster.Roster;
import jmri.profile.NullProfile;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonRequest;
import jmri.server.json.schema.JsonSchemaServiceCache;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

public class JsonConsistHttpServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonRequest request = new JsonRequest(Locale.ENGLISH, JSON.V5, JSON.GET, 42);

    @Test
    public void testDoGet() throws JsonException {
        JsonSchemaServiceCache cache = InstanceManager.getDefault(JsonSchemaServiceCache.class);
        DccLocoAddress address = new DccLocoAddress(3, false);
        InstanceManager.getDefault(ConsistManager.class).getConsist(address).add(new DccLocoAddress(1234, true), true);
        JsonConsistHttpService service = new JsonConsistHttpService(mapper);
        JsonNode result = service.doGet(JsonConsist.CONSIST, "3", mapper.createObjectNode(), request);
        assertDoesNotThrow(() -> cache.validateMessage(result, true, request));
        JsonNode data = result.path(JSON.DATA);
        assertEquals(3, data.path(JSON.ADDRESS).asInt());
        assertEquals("3(S)", data.path(JSON.NAME).asText());
        assertEquals(1, data.path(JSON.ENGINES).size());
    }

    @Test
    public void testDoPost() throws JsonException {
        JsonSchemaServiceCache cache = InstanceManager.getDefault(JsonSchemaServiceCache.class);
        Consist consist = InstanceManager.getDefault(ConsistManager.class).getConsist(new DccLocoAddress(3, false));
        JsonConsistHttpService service = new JsonConsistHttpService(mapper);
        ObjectNode data = mapper.createObjectNode().put(JSON.ADDRESS, 3)
                .put(JSON.NAME, "My Consist").put(JSON.TYPE, Consist.ADVANCED_CONSIST);
        assertDoesNotThrow(() -> cache.validateData(JsonConsist.CONSIST, data, false, request));
        JsonNode result = service.doPost(JsonConsist.CONSIST, "3", data, request);
        assertDoesNotThrow(() -> cache.validateMessage(result, true, request));
        assertEquals("My Consist", result.path(JSON.DATA).path(JSON.NAME).asText());
        assertEquals("My Consist", consist.getConsistID());
    }

    @Test
    public void testClientMessagesValidate() {
        JsonSchemaServiceCache cache = InstanceManager.getDefault(JsonSchemaServiceCache.class);
        ObjectNode data = mapper.createObjectNode().put(JSON.ADDRESS, 3);
        assertDoesNotThrow(() -> cache.validateData(JsonConsist.CONSIST, data, false, request));
        data.put(JSON.IS_LONG_ADDRESS, false).put(JSON.NAME, "My Consist").put(JSON.TYPE, Consist.CS_CONSIST);
        assertDoesNotThrow(() -> cache.validateData(JsonConsist.CONSIST, data, false, request));
        data.put(JSON.TYPE, 2);
        assertThrows(JsonException.class, () -> cache.validateData(JsonConsist.CONSIST,
                data, false, request));
        JUnitAppender.assertWarnMessageStartingWith("JSON Validation Error");
    }

    /**
     * What the server sends for a consist is a valid message from a client. The
     * sizeLimit is read only and is ignored, whatever its value.
     *
     * @throws JsonException if unexpected exception occurs
     */
    @Test
    public void testReadOnlyPropertiesAreIgnored() throws JsonException {
        JsonSchemaServiceCache cache = InstanceManager.getDefault(JsonSchemaServiceCache.class);
        InstanceManager.getDefault(ConsistManager.class).getConsist(new DccLocoAddress(3, false))
                .add(new DccLocoAddress(1234, true), true);
        JsonConsistHttpService service = new JsonConsistHttpService(mapper);
        ObjectNode before = service.doGet(JsonConsist.CONSIST, "3", mapper.createObjectNode(), request)
                .path(JSON.DATA).deepCopy();

        assertDoesNotThrow(() -> cache.validateData(JsonConsist.CONSIST, before, false, request));
        service.doPost(JsonConsist.CONSIST, "3", before, request);
        assertEquals(before, service.doGet(JsonConsist.CONSIST, "3", mapper.createObjectNode(), request)
                .path(JSON.DATA));

        ObjectNode sizeLimit = before.deepCopy().put(JSON.SIZE_LIMIT, 1);
        assertDoesNotThrow(() -> cache.validateData(JsonConsist.CONSIST, sizeLimit, false, request));
        service.doPost(JsonConsist.CONSIST, "3", sizeLimit, request);
        assertEquals(before, service.doGet(JsonConsist.CONSIST, "3", mapper.createObjectNode(), request)
                .path(JSON.DATA), "sizeLimit is read only");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        Roster.getDefault().setRosterLocation("");
        InstanceManager.setDefault(ConsistPreferencesManager.class, new ConsistPreferencesManager());
        InstanceManager.setDefault(ConsistManager.class, new TestConsistManager());
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
