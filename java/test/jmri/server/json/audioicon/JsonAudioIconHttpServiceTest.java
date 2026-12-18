package jmri.server.json.audioicon;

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

public class JsonAudioIconHttpServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonRequest request = new JsonRequest(Locale.ENGLISH, JSON.V5, JSON.GET, 42);
    private final JsonAudioIconHttpService service = new JsonAudioIconHttpService(mapper);

    @Test
    public void testDoGet() throws JsonException {
        JsonSchemaServiceCache cache = InstanceManager.getDefault(JsonSchemaServiceCache.class);
        // over the web socket, the identity is in the data
        JsonNode data = mapper.createObjectNode().put(JSON.AUDIO_ICON_IDENTITY, 3);
        JsonNode result = service.doGet(JsonAudioIconServiceFactory.AUDIO_ICON, "audioicon", data, request);
        assertDoesNotThrow(() -> cache.validateMessage(result, true, request));
        assertEquals(3, result.path(JSON.DATA).path(JSON.AUDIO_ICON_IDENTITY).asInt());
        // over HTTP, the identity is the name
        JsonNode http = service.doGet(JsonAudioIconServiceFactory.AUDIO_ICON, "5", mapper.createObjectNode(), request);
        assertDoesNotThrow(() -> cache.validateMessage(http, true, request));
        assertEquals(5, http.path(JSON.DATA).path(JSON.AUDIO_ICON_IDENTITY).asInt());
    }

    @Test
    public void testDoGetWithoutIdentity() {
        JsonException ex = assertThrows(JsonException.class, () -> service.doGet(JsonAudioIconServiceFactory.AUDIO_ICON,
                "audioicon", mapper.createObjectNode(), request));
        assertEquals(400, ex.getCode());
        assertEquals("Invalid identity: audioicon", ex.getMessage());
        assertEquals(42, ex.getId());
    }

    @Test
    public void testMessagesValidate() {
        JsonSchemaServiceCache cache = InstanceManager.getDefault(JsonSchemaServiceCache.class);
        JsonNode client = mapper.createObjectNode().put(JSON.AUDIO_ICON_IDENTITY, 3);
        assertDoesNotThrow(() -> cache.validateData(JsonAudioIconServiceFactory.AUDIO_ICON, client, false, request));
        JsonNode server = mapper.createObjectNode().put(JSON.AUDIO_ICON_IDENTITY, 3)
                .put(JSON.AUDIO_COMMAND, JSON.AUDIO_COMMAND_PLAY)
                .put(JSON.AUDIO_COMMAND_PLAY_NUM_LOOPS, 2);
        assertDoesNotThrow(() -> cache.validateData(JsonAudioIconServiceFactory.AUDIO_ICON, server, true, request));
        // what the server sends is a valid client message; command and playNumLoops are read only
        assertDoesNotThrow(() -> cache.validateData(JsonAudioIconServiceFactory.AUDIO_ICON, server, false, request));
        assertThrows(JsonException.class, () -> cache.validateData(JsonAudioIconServiceFactory.AUDIO_ICON,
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
