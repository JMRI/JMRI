package jmri.server.json.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;

import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Memory;
import jmri.MemoryManager;
import jmri.Reporter;
import jmri.ReporterManager;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterConfigManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.profile.ProfileManager;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonNamedBeanHttpServiceTestBase;
import jmri.server.json.JsonRequest;
import jmri.server.json.idtag.JsonIdTag;
import jmri.server.json.roster.JsonRoster;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 *
 * @author Paul Bender
 * @author Randall Wood
 */
public class JsonMemoryHttpServiceTest extends JsonNamedBeanHttpServiceTestBase<Memory, JsonMemoryHttpService> {

    @Test
    @Override
    public void testDoGet() throws JmriException, JsonException {
        MemoryManager manager = InstanceManager.getDefault(MemoryManager.class);
        Memory memory1 = manager.provideMemory("IM1"); // no value
        // properties of each kind, to check the shape the schema describes
        memory1.setProperty("text", "value");
        memory1.setProperty("number", 42);
        memory1.setProperty("empty", null);
        JsonNode result;
        result = service.doGet(JsonMemory.MEMORY, "IM1", service.getObjectMapper().createObjectNode(), new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals(JsonMemory.MEMORY, result.path(JSON.TYPE).asText());
        assertEquals("IM1", result.path(JSON.DATA).path(JSON.NAME).asText());
        // JSON node has the text "null" if memory is null
        assertEquals("null", result.path(JSON.DATA).path(JSON.VALUE).asText());
        memory1.setValue("throw");
        result = service.doGet(JsonMemory.MEMORY, "IM1", service.getObjectMapper().createObjectNode(), new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals("throw", result.path(JSON.DATA).path(JSON.VALUE).asText());
        memory1.setValue("close");
        result = service.doGet(JsonMemory.MEMORY, "IM1", service.getObjectMapper().createObjectNode(), new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals("close", result.path(JSON.DATA).path(JSON.VALUE).asText());
    }

    @Test
    public void testDoPost() throws JmriException, JsonException {
        MemoryManager manager = InstanceManager.getDefault(MemoryManager.class);
        Memory memory1 = manager.provideMemory("IM1");
        JsonNode result;
        JsonNode message;
        // set off
        message = mapper.createObjectNode().put(JSON.NAME, "IM1").put(JSON.VALUE, "close");
        result = service.doPost(JsonMemory.MEMORY, "IM1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertEquals("close", memory1.getValue());
        validate(result);
        assertEquals("close", result.path(JSON.DATA).path(JSON.VALUE).asText());
        // set on
        message = mapper.createObjectNode().put(JSON.NAME, "IM1").put(JSON.VALUE, "throw");
        result = service.doPost(JsonMemory.MEMORY, "IM1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertEquals("throw", memory1.getValue());
        validate(result);
        assertEquals("throw", result.path(JSON.DATA).path(JSON.VALUE).asText());
        // set null
        message = mapper.createObjectNode().put(JSON.NAME, "IM1").putNull(JSON.VALUE);
        result = service.doPost(JsonMemory.MEMORY, "IM1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertNull(memory1.getValue());
        assertEquals("null", result.path(JSON.DATA).path(JSON.VALUE).asText());
    }

    @Test
    public void testDoPut() throws JsonException {
        MemoryManager manager = InstanceManager.getDefault(MemoryManager.class);
        JsonNode message;
        // add a memory
        assertNull(manager.getMemory("IM1"));
        message = mapper.createObjectNode().put(JSON.NAME, "IM1").put(JSON.VALUE, "close");
        service.doPut(JsonMemory.MEMORY, "IM1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertNotNull(manager.getMemory("IM1"));
    }

    @Test
    public void testDoGetList() throws JsonException {
        MemoryManager manager = InstanceManager.getDefault(MemoryManager.class);
        JsonNode result;
        result = service.doGetList(JsonMemory.MEMORY, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertEquals(0, result.size());
        manager.provideMemory("IM1");
        manager.provideMemory("IM2");
        result = service.doGetList(JsonMemory.MEMORY, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertEquals(2, result.size());
    }

    @Test
    public void testDoGetObjectValues() throws JsonException {
        Memory memory1 = InstanceManager.getDefault(MemoryManager.class).provideMemory("IM1");
        // an IdTag or a Reporter as the value is sent as an object
        memory1.setValue(InstanceManager.getDefault(IdTagManager.class).provideIdTag("ID1"));
        JsonNode result = service.doGet(JsonMemory.MEMORY, "IM1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals("ID1", result.path(JSON.DATA).path(JSON.VALUE).path(JSON.DATA).path(JSON.NAME).asText());
        memory1.setValue(InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1"));
        result = service.doGet(JsonMemory.MEMORY, "IM1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals("IR1", result.path(JSON.DATA).path(JSON.VALUE).path(JSON.DATA).path(JSON.NAME).asText());
    }

    @Test
    public void testClientSchema() throws JsonException {
        Memory memory1 = InstanceManager.getDefault(MemoryManager.class).provideMemory("IM1");
        memory1.setValue("a value");
        memory1.setComment("a comment");
        // nulls clear the value and the comment
        JsonNode data = mapper.createObjectNode().put(JSON.NAME, "IM1").putNull(JSON.VALUE).putNull(JSON.COMMENT);
        validateData(JsonMemory.MEMORY, data, false);
        service.doPost(JsonMemory.MEMORY, "IM1", data, new JsonRequest(locale, JSON.V5, JSON.POST, 42));
        assertNull(memory1.getValue());
        assertNull(memory1.getComment());
    }

    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        service = new JsonMemoryHttpService(mapper);
        JUnitUtil.initIdTagManager();
        JUnitUtil.initReporterManager();
    }

    @AfterEach
    @Override
    public void tearDown() throws Exception {
        super.tearDown();
    }

    /**
     * A value that is an idTag, reporter or roster entry is kept when the
     * client sends back what the server sent, and a client can set one.
     */
    @Test
    public void testDoPostObjectValue() throws JsonException {
        JUnitUtil.initConfigureManager();
        JUnitUtil.initRosterConfigManager();
        InstanceManager.getDefault(RosterConfigManager.class).setRoster(ProfileManager.getDefault().getActiveProfile(),
                new Roster("java/test/jmri/server/json/roster/data/roster.xml"));
        RosterEntry entry = Roster.getDefault().getEntryForId("testEntry1");
        assertNotNull(entry);
        IdTag idTag = InstanceManager.getDefault(IdTagManager.class).provideIdTag("ID1");
        Reporter reporter = InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1");
        Memory memory = InstanceManager.getDefault(MemoryManager.class).provideMemory("IM1");
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.POST, 42);
        for (Object value : new Object[]{entry, idTag, reporter, Integer.valueOf(3), "text"}) {
            memory.setValue(value);
            JsonNode data = service.doGet(JsonMemory.MEMORY, "IM1", NullNode.getInstance(), request).path(JSON.DATA);
            validateData(JsonMemory.MEMORY, data, false);
            service.doPost(JsonMemory.MEMORY, "IM1", data, request);
            assertSame(value, memory.getValue(), "sent back unchanged");
            if (data.path(JSON.VALUE).isObject()) {
                memory.setValue("other");
                service.doPost(JsonMemory.MEMORY, "IM1", data, request);
                assertSame(value, memory.getValue(), "set by the client");
            }
        }
        // an item that does not exist, and an object that is not a message for one of these types
        ObjectNode missing = mapper.createObjectNode().put(JSON.NAME, "IM1");
        missing.putObject(JSON.VALUE).put(JSON.TYPE, JsonRoster.ROSTER_ENTRY).putObject(JSON.DATA).put(JSON.NAME, "none");
        JsonException ex = assertThrows(JsonException.class, () -> service.doPost(JsonMemory.MEMORY, "IM1", missing, request));
        assertEquals(404, ex.getCode());
        ObjectNode invalid = mapper.createObjectNode().put(JSON.NAME, "IM1");
        invalid.putObject(JSON.VALUE).put("notAMessage", true);
        ex = assertThrows(JsonException.class, () -> service.doPost(JsonMemory.MEMORY, "IM1", invalid, request));
        assertEquals(400, ex.getCode());
        assertEquals("text", memory.getValue(), "value is not changed by an invalid message");
    }

    /**
     * A memory can hold an item that was deleted from its manager.
     */
    @Test
    public void testDoPostDeletedObjectValue() throws JsonException {
        IdTagManager idTagManager = InstanceManager.getDefault(IdTagManager.class);
        ReporterManager reporterManager = InstanceManager.getDefault(ReporterManager.class);
        IdTag idTag = idTagManager.provideIdTag("ID1");
        Reporter reporter = reporterManager.provideReporter("IR1");
        idTagManager.deregister(idTag);
        reporterManager.deregister(reporter);
        Memory memory = InstanceManager.getDefault(MemoryManager.class).provideMemory("IM1");
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.POST, 42);
        for (Object value : new Object[]{idTag, reporter}) {
            memory.setValue(value);
            JsonNode data = service.doGet(JsonMemory.MEMORY, "IM1", NullNode.getInstance(), request).path(JSON.DATA);
            service.doPost(JsonMemory.MEMORY, "IM1", data, request);
            assertSame(value, memory.getValue(), "sent back unchanged");
        }
    }

    /**
     * An object or array that is not a complete idTag, reporter or roster
     * entry message is an error, and does not change the value.
     */
    @Test
    public void testDoPostMalformedValue() throws IOException {
        Memory memory = InstanceManager.getDefault(MemoryManager.class).provideMemory("IM1");
        memory.setValue("text");
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.POST, 42);
        for (String value : new String[]{"{}", "[]", "[1]",
                "{\"type\":\"turnout\",\"data\":{\"name\":\"IT1\"}}",
                "{\"type\":\"reporter\"}",
                "{\"type\":\"reporter\",\"data\":{}}",
                "{\"type\":\"idTag\",\"data\":{\"name\":null}}",
                "{\"type\":\"rosterEntry\",\"data\":{\"name\":3}}"}) {
            ObjectNode message = mapper.createObjectNode().put(JSON.NAME, "IM1");
            message.set(JSON.VALUE, mapper.readTree(value));
            JsonException ex = assertThrows(JsonException.class,
                    () -> service.doPost(JsonMemory.MEMORY, "IM1", message, request), value);
            assertEquals(400, ex.getCode(), value);
            assertEquals("text", memory.getValue(), value);
        }
    }

    /**
     * A message with an invalid value does not create or change a memory.
     */
    @Test
    public void testInvalidValueChangesNothing() {
        MemoryManager manager = InstanceManager.getDefault(MemoryManager.class);
        Memory memory = manager.provideMemory("IM1");
        ObjectNode message = mapper.createObjectNode().put(JSON.USERNAME, "new name").put(JSON.COMMENT, "new comment");
        message.putObject(JSON.VALUE).put(JSON.TYPE, JsonIdTag.IDTAG).putObject(JSON.DATA).put(JSON.NAME, "ID99");
        JsonException ex = assertThrows(JsonException.class, () -> service.doPost(JsonMemory.MEMORY, "IM1",
                message, new JsonRequest(locale, JSON.V5, JSON.POST, 42)));
        assertEquals(404, ex.getCode());
        assertNull(memory.getUserName(), "user name is not changed");
        assertNull(memory.getComment(), "comment is not changed");
        ex = assertThrows(JsonException.class, () -> service.doPut(JsonMemory.MEMORY, "IM2",
                message, new JsonRequest(locale, JSON.V5, JSON.PUT, 42)));
        assertEquals(404, ex.getCode());
        assertNull(manager.getMemory("IM2"), "memory is not created");
    }
}
