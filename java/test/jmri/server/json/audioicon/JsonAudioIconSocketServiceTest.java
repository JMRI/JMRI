package jmri.server.json.audioicon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Locale;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.jmrit.display.AudioIcon;
import jmri.jmrit.display.EditorScaffold;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonMockConnection;
import jmri.server.json.JsonRequest;
import jmri.server.json.JsonServerPreferences;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

public class JsonAudioIconSocketServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonRequest request = new JsonRequest(Locale.ENGLISH, JSON.V5, JSON.GET, 42);

    @Test
    @DisabledIfHeadless
    public void testPlayAndStop() throws IOException, JmriException, JsonException {
        EditorScaffold editor = new EditorScaffold("Audio Icon Test Panel");
        AudioIcon icon = new AudioIcon("icon", editor);
        JsonMockConnection connection = new JsonMockConnection((DataOutputStream) null);
        JsonAudioIconSocketService service = new JsonAudioIconSocketService(connection);
        JsonNode data = mapper.createObjectNode().put(JSON.AUDIO_ICON_IDENTITY, icon.getIdentity());
        service.onMessage(JsonAudioIconServiceFactory.AUDIO_ICON, data, request);
        assertMessage(connection, icon, JSON.AUDIO_COMMAND_NONE);
        icon.play();
        assertMessage(connection, icon, JSON.AUDIO_COMMAND_PLAY);
        icon.stop();
        assertMessage(connection, icon, JSON.AUDIO_COMMAND_STOP);
        service.onClose();
        JUnitUtil.dispose(editor);
    }

    @Test
    public void testOnMessageWithoutIdentity() {
        JsonMockConnection connection = new JsonMockConnection((DataOutputStream) null);
        JsonAudioIconSocketService service = new JsonAudioIconSocketService(connection);
        JsonException ex = assertThrows(JsonException.class, () -> service.onMessage(
                JsonAudioIconServiceFactory.AUDIO_ICON, mapper.createObjectNode(), request));
        assertEquals(400, ex.getCode());
    }

    // the connection makes sure that the message agrees with the server schema
    private void assertMessage(JsonMockConnection connection, AudioIcon icon, String command) {
        JsonNode data = connection.getMessage().path(JSON.DATA);
        assertEquals(icon.getIdentity(), data.path(JSON.AUDIO_ICON_IDENTITY).asInt());
        assertEquals(command, data.path(JSON.AUDIO_COMMAND).asText());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        InstanceManager.getDefault(JsonServerPreferences.class).setValidateServerMessages(true);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
