package jmri.server.json.time;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import jmri.InstanceManager;
import jmri.Timebase;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonHttpServiceTestBase;
import jmri.server.json.JsonRequest;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class JsonTimeHttpServiceTest extends JsonHttpServiceTestBase<JsonTimeHttpService> {

    @Test
    public void doGetList() throws JsonException {
        Timebase manager = InstanceManager.getDefault(Timebase.class);
        JsonNode array = service.doGetList(JSON.TIME, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(array);
        assertEquals( 1, array.size(), "One element in array");
        assertTrue( array.get(0).isObject(), "First element is a JSON object");
        assertEquals( JSON.TIME, array.get(0).path(JSON.TYPE).asText(), "JSON object type is \"time\"");
        assertTrue( array.get(0).path(JSON.DATA).path(JSON.TIME).isTextual(), "time property");
        assertEquals( manager.getRate(), array.get(0).path(JSON.DATA).path(JSON.RATE).asDouble(), 0.0, "rate property");
        assertEquals( JSON.ON, array.get(0).path(JSON.DATA).path(JSON.STATE).asInt(), "running state");
    }

    @Test
    public void testDoPost() throws JsonException {
        JsonNode data = mapper.createObjectNode().put(JSON.STATE, JSON.OFF).put(JSON.RATE, 4.0);
        validateData(JSON.TIME, data, false);
        JsonNode result = service.doPost(JSON.TIME, null, data, new JsonRequest(locale, JSON.V5, JSON.POST, 0));
        validate(result);
        assertEquals( JSON.OFF, result.path(JSON.DATA).path(JSON.STATE).asInt(), "stopped state");
        assertEquals( 4.0, result.path(JSON.DATA).path(JSON.RATE).asDouble(), 0.0, "rate property");
    }

    @Test
    public void doPostStopRefusedByClock() {
        // the computer clock can't stop
        JUnitUtil.useComputerTimeProvider();
        ObjectNode data = mapper.createObjectNode().put(JSON.STATE, JSON.OFF);
        JsonException ex = assertThrows(JsonException.class,
                () -> service.doPost(JSON.TIME, null, data, new JsonRequest(locale, JSON.V5, JSON.POST, 0)));
        assertEquals(409, ex.getCode(), "conflict");
    }

    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        service = new JsonTimeHttpService(mapper);
    }

    @AfterEach
    @Override
    public void tearDown() throws Exception {
        super.tearDown();
    }
}
