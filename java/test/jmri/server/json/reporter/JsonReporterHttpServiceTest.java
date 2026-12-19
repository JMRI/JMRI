package jmri.server.json.reporter;

import static jmri.server.json.reporter.JsonReporter.REPORTER;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import javax.annotation.Nonnull;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Reporter;
import jmri.ReporterManager;
import jmri.jmrit.operations.locations.Location;
import jmri.jmrit.operations.locations.LocationManager;
import jmri.jmrix.internal.InternalReporterManager;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonNamedBeanHttpServiceTestBase;
import jmri.server.json.JsonRequest;
import jmri.util.JUnitAppender;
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
public class JsonReporterHttpServiceTest extends JsonNamedBeanHttpServiceTestBase<Reporter, JsonReporterHttpService> {

    @Test
    @Override
    public void testDoGet() throws JmriException, JsonException {
        ReporterManager manager = InstanceManager.getDefault(ReporterManager.class);
        Reporter reporter1 = manager.provideReporter("IR1"); // no value
        // properties of each kind, to check the shape the schema describes
        reporter1.setProperty("text", "value");
        reporter1.setProperty("number", 42);
        reporter1.setProperty("empty", null);
        JsonNode result;
        result = service.doGet(REPORTER, "IR1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals(REPORTER, result.path(JSON.TYPE).asText());
        assertEquals("IR1", result.path(JSON.DATA).path(JSON.NAME).asText());
        // JSON node has the text "null" if reporter is null
        assertEquals("null", result.path(JSON.DATA).path(JsonReporter.REPORT).asText());
        reporter1.setReport("throw");
        result = service.doGet(REPORTER, "IR1", service.getObjectMapper().createObjectNode(), new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals("throw", result.path(JSON.DATA).path(JsonReporter.REPORT).asText());
        reporter1.setReport("close");
        result = service.doGet(REPORTER, "IR1", service.getObjectMapper().createObjectNode(), new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals("close", result.path(JSON.DATA).path(JsonReporter.REPORT).asText());
        // Request a non-existent reporter
        JsonException ex = assertThrows( JsonException.class, () ->
            service.doGet(REPORTER, "IR2", service.getObjectMapper().createObjectNode(),
                new JsonRequest(locale, JSON.V5, JSON.GET, 42)),
            "Expected exception not thrown.");
        assertEquals(404, ex.getCode());
    }

    @Test
    public void testDoPost() throws JmriException, JsonException {
        ReporterManager manager = InstanceManager.getDefault(ReporterManager.class);
        Reporter reporter1 = manager.provideReporter("IR1");
        reporter1.setUserName("test reporter");
        JsonNode result;
        JsonNode message;
        // set non-null report
        message = mapper.createObjectNode().put(JSON.NAME, "IR1").put(JsonReporter.REPORT, "close");
        result = service.doPost(REPORTER, "IR1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertEquals("close", reporter1.getCurrentReport());
        validate(result);
        assertEquals("close", result.path(JSON.DATA).path(JsonReporter.REPORT).asText());
        // set different non-null report 
        message = mapper.createObjectNode().put(JSON.NAME, "IR1").put(JsonReporter.REPORT, "throw");
        result = service.doPost(REPORTER, "IR1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertEquals("throw", reporter1.getCurrentReport());
        validate(result);
        assertEquals("throw", result.path(JSON.DATA).path(JsonReporter.REPORT).asText());
        // set null report
        message = mapper.createObjectNode().put(JSON.NAME, "IR1").putNull(JsonReporter.REPORT);
        result = service.doPost(REPORTER, "IR1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertNull(reporter1.getCurrentReport());
        assertEquals("null", result.path(JSON.DATA).path(JsonReporter.REPORT).asText());
        // set new user name
        message = mapper.createObjectNode().put(JSON.NAME, "IR1").put(JSON.USERNAME, "TEST REPORTER");
        assertEquals( "test reporter", reporter1.getUserName(), "expected name");
        result = service.doPost(REPORTER, "IR1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertEquals( "TEST REPORTER", reporter1.getUserName(), "new name");
        validate(result);
        assertEquals( "TEST REPORTER", result.path(JSON.DATA).path(JSON.USERNAME).asText(),
            "new name in JSON");
        // set comment
        message = mapper.createObjectNode().put(JSON.NAME, "IR1").put(JSON.COMMENT, "a comment");
        assertNull( reporter1.getComment(), "null comment");
        result = service.doPost(REPORTER, "IR1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertEquals( "a comment", reporter1.getComment(), "new comment");
        validate(result);
        assertEquals( "a comment", result.path(JSON.DATA).path(JSON.COMMENT).asText(),
            "new comment in JSON");
        // post non-existent reporter
        JsonException ex = assertThrows( JsonException.class, () -> {
            // set off
            JsonNode messageEx = mapper.createObjectNode().put(JSON.NAME, "JR1").put(JsonReporter.REPORT, "close");
            service.doPost(REPORTER, "JR1", messageEx, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        }, "Expected exception not thrown ");
        assertEquals( 404, ex.getCode(), "Not found thrown");
    }

    /**
     * A report that is an idTag is kept when the client sends back what the
     * server sent.
     */
    @Test
    public void testDoPostIdTagReport() throws JsonException {
        JUnitUtil.initIdTagManager();
        Reporter reporter = InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1");
        IdTag idTag = InstanceManager.getDefault(IdTagManager.class).provideIdTag("ID1");
        reporter.setReport(idTag);
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.POST, 42);
        ObjectNode data = service.doGet(REPORTER, "IR1", NullNode.getInstance(), request).path(JSON.DATA).deepCopy();
        service.doPost(REPORTER, "IR1", data, request);
        assertSame(idTag, reporter.getCurrentReport(), "current report is kept");
        assertSame(idTag, reporter.getLastReport(), "last report is kept");
        service.doPost(REPORTER, "IR1", data.put(JsonReporter.REPORT, "other"), request);
        assertEquals("other", reporter.getCurrentReport(), "a different report is set");
    }

    @Test
    public void testDoPut() throws JsonException {
        ReporterManager manager = InstanceManager.getDefault(ReporterManager.class);
        JsonNode message;
        // add a reporter
        assertNull(manager.getReporter("IR1"));
        message = mapper.createObjectNode().put(JSON.NAME, "IR1").put(JsonReporter.REPORT, "close");
        service.doPut(REPORTER, "IR1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertNotNull(manager.getReporter("IR1"));
        // add a reporter with invalid name
        assertNull(manager.getReporter("JR1"));
        // create a default reporter manager that overrides provide() to require valid system name
        // this allows testing that invalid names are reported to clients correctly
        InstanceManager.setDefault(ReporterManager.class, new InternalReporterManager(InstanceManager.getDefault(InternalSystemConnectionMemo.class)) {
            @Nonnull
            @Override
            public Reporter provide(@Nonnull String name) {
                return this.newReporter(name, null);
            }
        });
        JsonNode messageEx = mapper.createObjectNode().put(JSON.NAME, "JR1").put(JsonReporter.REPORT, "close");
        JsonException ex = assertThrows( JsonException.class, () ->
            service.doPut(REPORTER, "JR1", messageEx,
                new JsonRequest(locale, JSON.V5, JSON.GET, 42)),
            "JR1 should not have been created");
        JUnitAppender.assertErrorMessageStartsWith("Invalid system name for reporter");
        assertEquals( 400, ex.getCode(), "400 name was invalid");
    }

    @Test
    public void testDoGetHardwareState() throws JmriException, JsonException {
        Reporter reporter1 = InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1");
        // a LocoNet transponding reporter uses the loco address as its state
        reporter1.setState(1234);
        JsonNode result = service.doGet(REPORTER, "IR1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals(1234, result.path(JSON.DATA).path(JSON.STATE).asInt());
    }

    @Test
    public void testClientSchema() throws JsonException {
        Reporter reporter1 = InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1");
        reporter1.setReport("throw");
        reporter1.setComment("a comment");
        // nulls clear the report and the comment
        ObjectNode data = mapper.createObjectNode().put(JSON.NAME, "IR1").putNull(JsonReporter.REPORT).putNull(JSON.COMMENT);
        validateData(REPORTER, data, false);
        service.doPost(REPORTER, "IR1", data, new JsonRequest(locale, JSON.V5, JSON.POST, 42));
        assertNull(reporter1.getCurrentReport());
        assertNull(reporter1.getComment());
        // state is read only: it can be sent but is ignored
        int state = reporter1.getState();
        JsonNode withState = mapper.createObjectNode().put(JSON.NAME, "IR1").put(JSON.STATE, state + 1);
        validateData(REPORTER, withState, false);
        service.doPost(REPORTER, "IR1", withState, new JsonRequest(locale, JSON.V5, JSON.POST, 42));
        assertEquals(state, reporter1.getState());
    }

    @Test
    @Override
    public void testDoDelete() throws JsonException {
        ReporterManager manager = InstanceManager.getDefault(ReporterManager.class);
        Reporter reporter1 = manager.provide("IR1");
        Location location1 = new Location("1", "Location 1");
        location1.setReporter(reporter1);
        InstanceManager.getDefault(LocationManager.class).register(location1);
        ObjectNode message = mapper.createObjectNode();
        assertNotNull(message);
        // add a reporter
        assertNotNull(manager.getReporter("IR1"));
        service.doDelete(REPORTER, "IR1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertNull(manager.getReporter("IR1"));
        manager.provide("IR1").addPropertyChangeListener(new PropertyChangeListener() {

            @Override
            public void propertyChange(PropertyChangeEvent evt) {
                // do nothing
            }
        }, "IR1", "Test Listener");
        // delete an idTag with a named listener ref
        assertNotNull(manager.getReporter("IR1"));
        message = mapper.createObjectNode().put(JSON.NAME, "IR1");
        JsonException ex = assertThrows( JsonException.class, () ->
            service.doDelete(REPORTER, "IR1", NullNode.getInstance(),
                new JsonRequest(locale, JSON.V5, JSON.GET, 0)),
            "Expected exception not thrown");
        assertEquals(409, ex.getCode());
        assertEquals(1, ex.getAdditionalData().path(JSON.CONFLICT).size());
        assertEquals("Test Listener", ex.getAdditionalData().path(JSON.CONFLICT).path(0).asText());
        message = message.put(JSON.FORCE_DELETE, ex.getAdditionalData().path(JSON.FORCE_DELETE).asText());
        validate(ex.getJsonMessage());
        ObjectNode forceDelete = service.getObjectMapper().createObjectNode().put(JSON.NAME, "IR1")
                .put(JSON.FORCE_DELETE, ex.getAdditionalData().path(JSON.FORCE_DELETE).asText());
        validate(service.getType(), service.message(service.getType(), forceDelete, JSON.DELETE, 0), false);
        assertNotNull(manager.getReporter("IR1"));
        // will throw if prior catch failed
        service.doDelete(REPORTER, "IR1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertNull(manager.getBySystemName("IR1"));
        ex = assertThrows( JsonException.class, () ->
            service.doDelete(REPORTER, "IR1", NullNode.getInstance(),
                new JsonRequest(locale, JSON.V5, JSON.GET, 0)),
            "deleting again should throw an exception.");
        assertEquals(404, ex.getCode());
    }

    @Test
    public void testDoGetList() throws JsonException {
        ReporterManager manager = InstanceManager.getDefault(ReporterManager.class);
        JsonNode result;
        result = service.doGetList(REPORTER, mapper.createObjectNode(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertEquals(0, result.size());
        manager.provideReporter("IR1");
        manager.provideReporter("IR2");
        result = service.doGetList(REPORTER, mapper.createObjectNode(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertEquals(2, result.size());
    }

    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        service = new JsonReporterHttpService(mapper);
        JUnitUtil.initReporterManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initDebugThrottleManager();
    }

    @AfterEach
    @Override
    public void tearDown() throws Exception {
        super.tearDown();
    }

}
