package jmri.server.json.panel;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Locale;

import jmri.InstanceManager;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonRequest;
import jmri.server.json.schema.JsonSchemaServiceCache;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

public class JsonPanelHttpServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonRequest request = new JsonRequest(Locale.ENGLISH, JSON.V5, JSON.GET, 0);

    @Test
    public void testDisplayOptionsMessagesValidate() {
        JsonSchemaServiceCache cache = InstanceManager.getDefault(JsonSchemaServiceCache.class);
        ObjectNode client = mapper.createObjectNode().put(JSON.NAME, "My Panel");
        assertDoesNotThrow(() -> cache.validateData(JsonPanelServiceFactory.PANEL_DISPLAY_OPTIONS,
                client, false, request));
        ObjectNode server = mapper.createObjectNode().put(JSON.NAME, "My Panel")
                .put(JSON.VALUE, "displayOptionsChanged");
        assertDoesNotThrow(() -> cache.validateData(JsonPanelServiceFactory.PANEL_DISPLAY_OPTIONS,
                server, true, request));
        // what the server sends is a valid client message; value is read only
        assertDoesNotThrow(() -> cache.validateData(JsonPanelServiceFactory.PANEL_DISPLAY_OPTIONS,
                server, false, request));
        ObjectNode bad = mapper.createObjectNode().put(JSON.VALUE, "displayOptionsChanged");
        assertThrows(JsonException.class, () -> cache.validateData(JsonPanelServiceFactory.PANEL_DISPLAY_OPTIONS,
                bad, true, request));
        JUnitAppender.assertWarnMessageStartingWith("JSON Validation Error");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
