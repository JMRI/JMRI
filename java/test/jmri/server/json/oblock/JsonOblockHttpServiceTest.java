package jmri.server.json.oblock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jmri.*;
import jmri.jmrit.logix.OBlock;
import jmri.jmrit.logix.OBlockManager;
import jmri.jmrit.logix.Warrant;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonNamedBeanHttpServiceTestBase;
import jmri.server.json.JsonRequest;
//import jmri.server.json.reporter.JsonReporter;
import jmri.server.json.sensor.JsonSensor;
import jmri.util.JUnitUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 *
 * @author Randall Wood Copyright 2018
 * @author Egbert Broerse Copyright 2020
 */
public class JsonOblockHttpServiceTest extends JsonNamedBeanHttpServiceTestBase<OBlock, JsonOblockHttpService> {

    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        service = new JsonOblockHttpService(mapper);
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initDebugPowerManager();
        JUnitUtil.initReporterManager();
    }

    @AfterEach
    @Override
    public void tearDown() throws Exception {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        super.tearDown();
    }

    @Test
    @Override
    public void testDoGet() throws JmriException, IOException, JsonException {
        OBlockManager manager = InstanceManager.getDefault(OBlockManager.class);
        OBlock oblock1 = manager.provideOBlock("OB1");
        // properties of each kind, to check the shape the schema describes
        oblock1.setProperty("text", "value");
        oblock1.setProperty("number", 42);
        oblock1.setProperty("empty", null);
        Sensor sensor1 = InstanceManager.getDefault(SensorManager.class).provide("IS1");
        JsonNode result;
        // test block with defaults
        result = service.doGet(JsonOblock.OBLOCK, "OB1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertEquals(JsonOblock.OBLOCK, result.path(JSON.TYPE).asText());
        assertEquals("OB1", result.path(JSON.DATA).path(JSON.NAME).asText());
        assertEquals(JSON.UNKNOWN, result.path(JSON.DATA).path(JsonOblock.STATUS).asInt());
        assertTrue(result.path(JSON.DATA).path(JsonOblock.WARRANT).isNull());
        assertTrue(result.path(JSON.ID).isMissingNode());
        // set block state and value
        oblock1.setState(OBlock.OCCUPIED);
        oblock1.setValue("value is not empty");
        JUnitUtil.waitFor(() -> {
            return oblock1.getState() == Block.OCCUPIED;
        }, "OBlock to become occupied");
        result = service.doGet(JsonOblock.OBLOCK, "OB1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertEquals(JSON.ACTIVE, result.path(JSON.DATA).path(JsonOblock.STATUS).asInt());
        // change oblock state
        oblock1.setState(Block.UNOCCUPIED);
        result = service.doGet(JsonOblock.OBLOCK, "OB1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertEquals(JSON.INACTIVE, result.path(JSON.DATA).path(JsonOblock.STATUS).asInt());
        // add a sensor and reporter to the oblock
        oblock1.setSensor(sensor1.getSystemName());
        result = service.doGet(JsonOblock.OBLOCK, "OB1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertEquals(sensor1.getSystemName(), result.path(JSON.DATA).path(JsonSensor.SENSOR).asText());
        JsonException ex = assertThrows( JsonException.class, () -> {
            // add an invalid oblock by using a turnout name instead of an oblock name
            assertNull(manager.getOBlock("IT1"));
            service.doGet(JsonOblock.OBLOCK, "IT1", NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        },"Expected exception not thrown.");
        assertEquals(404, ex.getCode());
    }

    @Test
    public void testDoPost() throws JmriException, IOException, JsonException {
        OBlockManager manager = InstanceManager.getDefault(OBlockManager.class);
        OBlock oblock1 = manager.provideOBlock("OB1");
        // set off
        JsonNode message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.STATUS, JSON.INACTIVE);
        JsonNode result = service.doPost(JsonOblock.OBLOCK, "OB1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertEquals(Block.UNOCCUPIED, oblock1.getState());
        validate(result);
        assertEquals(JSON.INACTIVE, result.path(JSON.DATA).path(JsonOblock.STATUS).asInt());
        // set on
        message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.STATUS, JSON.ACTIVE);
        result = service.doPost(JsonOblock.OBLOCK, "OB1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertEquals(Block.OCCUPIED, oblock1.getState());
        validate(result);
        assertEquals(JSON.ACTIVE, result.path(JSON.DATA).path(JsonOblock.STATUS).asInt());
        // set unknown - remains on
        message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.STATUS, JSON.UNKNOWN);
        result = service.doPost(JsonOblock.OBLOCK, "OB1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertEquals(Block.OCCUPIED, oblock1.getState());
        validate(result);
        assertEquals(JSON.ACTIVE, result.path(JSON.DATA).path(JsonOblock.STATUS).asInt());
        // set invalid state
        JsonNode messageEx = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.STATUS, 111); // Invalid value
        JsonException ex = assertThrows( JsonException.class, () ->
            service.doPost(JsonOblock.OBLOCK, "OB1", messageEx,
                new JsonRequest(locale, JSON.V5, JSON.GET, 0)),
            "Expected exception not thrown.");
        assertEquals(400, ex.getCode());

        assertEquals(Block.OCCUPIED, oblock1.getState());
        // set value
        message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JSON.VALUE, "some value");
        assertNull( oblock1.getValue(), "Null block value");
        service.doPost(JsonOblock.OBLOCK, "OB1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertEquals( "some value", oblock1.getValue(), "Non-null block value");
        // set null value
        message = mapper.createObjectNode().put(JSON.NAME, "OB1").putNull(JSON.VALUE);
        assertNotNull( oblock1.getValue(), "Non-null block value");
        service.doPost(JsonOblock.OBLOCK, "OB1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertNull( oblock1.getValue(), "Null block value");
        // set non-existing sensor
        JsonNode messageEx2 = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonSensor.SENSOR, "IS1");
        assertNull( oblock1.getSensor(), "No sensor");
        ex = assertThrows( JsonException.class, () ->
            service.doPost(JsonOblock.OBLOCK, "OB1", messageEx2, new JsonRequest(locale, JSON.V5, JSON.GET, 0)),
            "Expected exception not thrown");
        assertEquals( 404, ex.getCode(), "404 Not Found");

        // set existing sensor
        Sensor sensor1 = InstanceManager.getDefault(SensorManager.class).provide("IS1");
        service.doPost(JsonOblock.OBLOCK, "OB1", messageEx2, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertEquals( sensor1, oblock1.getSensor(), "Block has sensor");
        // set null sensor
        message = mapper.createObjectNode().put(JSON.NAME, "OB1").putNull(JsonSensor.SENSOR);
        service.doPost(JsonOblock.OBLOCK, "OB1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertNull( oblock1.getSensor(), "Oblock has no sensor");
        // reporters not copied from JsonBlockHttpServiceTest since they are not used in OBlocks
        ex = assertThrows( JsonException.class, () -> {
            // add an invalid oblock by using a turnout name instead of a oblock name
            assertNull(manager.getOBlock("IT1"));
            JsonNode messageEx3 = mapper.createObjectNode().put(JSON.NAME, "II1").put(JsonOblock.STATUS, Block.UNOCCUPIED);
            service.doPost(JsonOblock.OBLOCK, "IT1", messageEx3, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        }, "Expected exception not thrown.");
        assertEquals(404, ex.getCode());
    }

    @Test
    public void testDoPostOutOfServiceAndError() throws JsonException {
        OBlock oblock1 = InstanceManager.getDefault(OBlockManager.class).provideOBlock("OB1");
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.POST, 42);
        // the same numbers a GET reports
        assertEquals(OBlock.OUT_OF_SERVICE, JSON.OUT_OF_SERVICE);
        assertEquals(OBlock.TRACK_ERROR, JSON.TRACK_ERROR);
        oblock1.setState(OBlock.OCCUPIED | OBlock.ALLOCATED);
        // out of service keeps the occupied and allocated flags
        JsonNode message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.STATUS, OBlock.OUT_OF_SERVICE);
        validateData(JsonOblock.OBLOCK, message, false);
        JsonNode result = service.doPost(JsonOblock.OBLOCK, "OB1", message, request);
        validate(result);
        assertEquals(OBlock.OCCUPIED | OBlock.ALLOCATED | OBlock.OUT_OF_SERVICE, oblock1.getState());
        assertEquals(oblock1.getState(), result.path(JSON.DATA).path(JsonOblock.STATUS).asInt());
        // track error keeps the other flags too
        message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.STATUS, OBlock.TRACK_ERROR);
        validateData(JsonOblock.OBLOCK, message, false);
        service.doPost(JsonOblock.OBLOCK, "OB1", message, request);
        assertEquals(OBlock.OCCUPIED | OBlock.ALLOCATED | OBlock.OUT_OF_SERVICE | OBlock.TRACK_ERROR, oblock1.getState());
    }

    @Test
    public void testClientSchema() throws JsonException {
        OBlock oblock1 = InstanceManager.getDefault(OBlockManager.class).provideOBlock("OB1");
        Sensor sensor1 = InstanceManager.getDefault(SensorManager.class).provide("IS1");
        oblock1.setComment("a comment");
        JsonNode data = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JSON.VALUE, "Train 1")
                .put(JsonSensor.SENSOR, "IS1").putNull(JSON.COMMENT);
        validateData(JsonOblock.OBLOCK, data, false);
        service.doPost(JsonOblock.OBLOCK, "OB1", data, new JsonRequest(locale, JSON.V5, JSON.POST, 42));
        assertEquals("Train 1", oblock1.getValue());
        assertEquals(sensor1, oblock1.getSensor());
        assertNull(oblock1.getComment());
    }

    @Test
    public void testDoPostTrainWithoutWarrant() {
        OBlockManager manager = InstanceManager.getDefault(OBlockManager.class);
        OBlock oblock1 = manager.provideOBlock("OB1");
        assertNull(oblock1.getWarrant());
        // the check comes before any change, including the comment
        JsonNode message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JSON.COMMENT, "new comment").put(JsonOblock.TRAIN, "Train 1");
        JsonException ex = assertThrows(JsonException.class,
                () -> service.doPost(JsonOblock.OBLOCK, "OB1", message, new JsonRequest(locale, JSON.V5, JSON.POST, 42)));
        assertEquals(400, ex.getCode());
        assertEquals("Property train is invalid for oblock OB1.", ex.getMessage());
        assertNull(oblock1.getComment());
        // a PUT with a train is refused before the OBlock is created
        JsonNode message2 = mapper.createObjectNode().put(JSON.NAME, "OB2").put(JsonOblock.TRAIN, "Train 1");
        ex = assertThrows(JsonException.class,
                () -> service.doPut(JsonOblock.OBLOCK, "OB2", message2, new JsonRequest(locale, JSON.V5, JSON.PUT, 42)));
        assertEquals(400, ex.getCode());
        assertNull(manager.getOBlock("OB2"));
        // null is what the server sends for an OBlock with no warrant, so it changes nothing
        JsonNode unchanged = mapper.createObjectNode().put(JSON.NAME, "OB1").putNull(JsonOblock.TRAIN);
        assertDoesNotThrow(() -> service.doPost(JsonOblock.OBLOCK, "OB1", unchanged, new JsonRequest(locale, JSON.V5, JSON.POST, 42)));
    }

    @Test
    public void testDoPostTrain() throws JsonException {
        OBlock oblock1 = InstanceManager.getDefault(OBlockManager.class).provideOBlock("OB1");
        Warrant warrant = new Warrant("IW1", "Warrant 1");
        assertNull(oblock1.allocate(warrant));
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.POST, 42);
        JsonNode message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.TRAIN, "Train 1");
        validateData(JsonOblock.OBLOCK, message, false);
        JsonNode result = service.doPost(JsonOblock.OBLOCK, "OB1", message, request);
        validate(result);
        assertEquals("Train 1", warrant.getTrainName());
        assertEquals("Train 1", result.path(JSON.DATA).path(JsonOblock.TRAIN).asText());
        // null clears the name
        message = mapper.createObjectNode().put(JSON.NAME, "OB1").putNull(JsonOblock.TRAIN);
        service.doPost(JsonOblock.OBLOCK, "OB1", message, request);
        assertEquals("", warrant.getTrainName());
    }

    @Test
    public void testDoPostTrainWhileRunning() {
        OBlock oblock1 = InstanceManager.getDefault(OBlockManager.class).provideOBlock("OB1");
        // a warrant that reports it is running a train
        Warrant warrant = new Warrant("IW1", "Warrant 1") {
            @Override
            public int getRunMode() {
                return MODE_RUN;
            }
        };
        warrant.setTrainName("Train 0");
        assertNull(oblock1.allocate(warrant));
        JsonNode message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.TRAIN, "Train 1");
        JsonException ex = assertThrows(JsonException.class,
                () -> service.doPost(JsonOblock.OBLOCK, "OB1", message, new JsonRequest(locale, JSON.V5, JSON.POST, 42)));
        assertEquals(400, ex.getCode());
        assertEquals("Property train is invalid for oblock OB1.", ex.getMessage());
        assertEquals("Train 0", warrant.getTrainName());
        // the same name can be sent back
        JsonNode unchanged = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.TRAIN, "Train 0");
        assertDoesNotThrow(() -> service.doPost(JsonOblock.OBLOCK, "OB1", unchanged, new JsonRequest(locale, JSON.V5, JSON.POST, 42)));
        assertEquals("Train 0", warrant.getTrainName());
    }

    /**
     * A PUT for an OBlock that exists follows the same train name rules as a POST.
     */
    @Test
    public void testDoPutTrainExisting() {
        OBlock oblock1 = InstanceManager.getDefault(OBlockManager.class).provideOBlock("OB1");
        Warrant warrant = new Warrant("IW1", "Warrant 1");
        warrant.setTrainName("Train 0");
        assertNull(oblock1.allocate(warrant));
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.PUT, 42);
        JsonNode unchanged = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.TRAIN, "Train 0");
        assertDoesNotThrow(() -> service.doPut(JsonOblock.OBLOCK, "OB1", unchanged, request));
        assertEquals("Train 0", warrant.getTrainName());
        JsonNode message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.TRAIN, "Train 1");
        assertDoesNotThrow(() -> service.doPut(JsonOblock.OBLOCK, "OB1", message, request));
        assertEquals("Train 1", warrant.getTrainName());
    }

    @Test
    public void testDoPut() throws IOException, JsonException {
        OBlockManager manager = InstanceManager.getDefault(OBlockManager.class);
        // add a Oblock
        assertNull(manager.getOBlock("OB1"));
        JsonNode message = mapper.createObjectNode().put(JSON.NAME, "OB1").put(JsonOblock.STATUS, Block.UNOCCUPIED);
        JsonNode result = service.doPut(JsonOblock.OBLOCK, "OB1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertNotNull(manager.getOBlock("OB1"));
        JsonException ex = assertThrows( JsonException.class, () -> {
            // add an invalid Oblock by using a turnout name instead of a Oblock name
            assertNull(manager.getOBlock("IT1"));
            JsonNode messageEx = mapper.createObjectNode().put(JSON.NAME, "II1").put(JsonOblock.STATUS, Block.UNOCCUPIED);
            service.doPut(JsonOblock.OBLOCK, "", messageEx, new JsonRequest(locale, JSON.V5, JSON.GET, 0)); // use an empty name to trigger exception
        }, "Expected exception not thrown.");
        assertEquals(400, ex.getCode());
    }

    @Test
    @Override
    public void testDoDelete() throws JsonException {
        assumeTrue(service != null, "protect against JUnit tests in Eclipse that test this class directly");
        OBlockManager manager = InstanceManager.getDefault(OBlockManager.class);
        ObjectNode message = mapper.createObjectNode();
        // delete non-existent bean
        JsonException ex = assertThrows( JsonException.class, () ->
            service.doDelete(service.getType(), "non-existant", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42)),
            "Expected exception not thrown.");
        assertEquals( 404, ex.getCode(), "Code is HTTP NOT FOUND");
        assertEquals( "Object type oblock named \"non-existant\" not found.", ex.getMessage(), "Message");
        assertEquals( 42, ex.getId(), "ID is 42");

        manager.createNewOBlock("OB1", null);
        // delete existing bean (no named listener)
        assertNotNull(manager.getBySystemName("OB1"));
        service.doDelete(service.getType(), "OB1", message, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        assertNull(manager.getBySystemName("OB1"));
        OBlock oblock = manager.createNewOBlock("OB1", null);
        assertNotNull(oblock);
        oblock.addPropertyChangeListener(evt -> {
            // do nothing
        }, "OB1", "Test Listener");
        // delete existing bean (with named listener)
        ex = assertThrows( JsonException.class, () ->
            service.doDelete(service.getType(), "OB1", message,
                new JsonRequest(locale, JSON.V5, JSON.GET, 42)),
            "Expected exception not thrown.");
        assertEquals(409, ex.getCode());
        assertEquals(1, ex.getAdditionalData().path(JSON.CONFLICT).size());
        assertEquals("Test Listener", ex.getAdditionalData().path(JSON.CONFLICT).path(0).asText());
        ObjectNode message2 = message.put(JSON.FORCE_DELETE, ex.getAdditionalData().path(JSON.FORCE_DELETE).asText());
        validate(ex.getJsonMessage());
        ObjectNode forceDelete = service.getObjectMapper().createObjectNode().put(JSON.NAME, "OB1")
                .put(JSON.FORCE_DELETE, ex.getAdditionalData().path(JSON.FORCE_DELETE).asText());
        validate(service.getType(), service.message(service.getType(), forceDelete, JSON.DELETE, 0), false);

        assertNotNull(manager.getBySystemName("OB1"));
        // will throw if prior catch failed
        service.doDelete(service.getType(), "OB1", message2, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertNull(manager.getBySystemName("OB1"));
        ex = assertThrows( JsonException.class, () ->
            // deleting again should throw an exception
            service.doDelete(service.getType(), "OB1", NullNode.getInstance(),
                new JsonRequest(locale, JSON.V5, JSON.GET, 0)),
            "Expected exception not thrown.");
        assertEquals(404, ex.getCode());
    }

    /**
     * Test of doGetList method, of class JsonOblockHttpService.
     * @throws JsonException rethrows any JsonExceptions from instance.doGetList()
     */
    @Test
    public void testDoGetList() throws JsonException {
        InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB9", null);
        JsonOblockHttpService instance = new JsonOblockHttpService(mapper);
        JsonNode result = instance.doGetList(JsonOblock.OBLOCK, mapper.createObjectNode(), new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        assertEquals(1, result.size());
        validate(result);
    }

    /**
     * Test of doSchema method, of class JsonOblockHttpService.
     *
     * @throws JsonException if something goes wrong
     */
    @Override
    @Test
    public void testDoSchema() throws JsonException {
        testDoSchema(JsonOblock.OBLOCK, JsonOblock.OBLOCKS);
    }

}
