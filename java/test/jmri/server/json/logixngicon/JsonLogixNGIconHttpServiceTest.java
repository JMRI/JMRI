package jmri.server.json.logixngicon;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Locale;

import jmri.InstanceManager;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonRequest;
import jmri.server.json.schema.JsonSchemaServiceCache;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

public class JsonLogixNGIconHttpServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonRequest request = new JsonRequest(Locale.ENGLISH, JSON.V5, JSON.GET, 42);

    @Test
    public void testDoPostErrors() {
        JsonLogixNGIconHttpService service = new JsonLogixNGIconHttpService(mapper);
        JsonException ex = assertThrows(JsonException.class, () -> service.doPost(
                JsonLogixNGIconServiceFactory.LOGIXNG_ICON, "logixngicon", mapper.createObjectNode(), request));
        assertEquals(400, ex.getCode());
        JsonNode unknown = mapper.createObjectNode().put("identity", 123456);
        ex = assertThrows(JsonException.class, () -> service.doPost(
                JsonLogixNGIconServiceFactory.LOGIXNG_ICON, "logixngicon", unknown, request));
        assertEquals(404, ex.getCode());
    }

    @Test
    public void testMessagesValidate() {
        JsonSchemaServiceCache cache = InstanceManager.getDefault(JsonSchemaServiceCache.class);
        JsonNode client = mapper.createObjectNode().put("identity", 3);
        assertDoesNotThrow(() -> cache.validateData(JsonLogixNGIconServiceFactory.LOGIXNG_ICON, client, false, request));
        assertDoesNotThrow(() -> cache.validateData(JsonLogixNGIconServiceFactory.LOGIXNG_ICON,
                mapper.createObjectNode(), true, request));
        assertThrows(JsonException.class, () -> cache.validateData(JsonLogixNGIconServiceFactory.LOGIXNG_ICON,
                mapper.createObjectNode(), false, request));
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
