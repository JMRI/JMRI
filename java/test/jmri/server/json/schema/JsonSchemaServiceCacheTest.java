package jmri.server.json.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;

import java.util.Locale;
import java.util.Set;

import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonHttpService;
import jmri.server.json.JsonRequest;
import jmri.server.json.JsonTestServiceFactory;
import jmri.server.json.idtag.JsonIdTag;
import jmri.server.json.loconet.JsonLoconetSlotUsage;
import jmri.server.json.memory.JsonMemory;
import jmri.server.json.operations.JsonOperations;
import jmri.server.json.sensor.JsonSensor;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author Randall Wood Copyright 2018
 */
public class JsonSchemaServiceCacheTest {

    private final Locale locale = Locale.ENGLISH;

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    /**
     * Get every service and every schema made available by JSON service
     * factories.
     */
    @Test
    public void testSchemas() {
        JsonSchemaServiceCache instance = new JsonSchemaServiceCache();
        JSON.VERSIONS.forEach(version -> instance.getTypes(version).forEach((type) -> {
            Set<JsonHttpService> services = instance.getServices(type, version);
            if (!type.equals(JSON.HELLO)) {
                assertEquals( 1, services.size(), "Only single service for type");
            } else {
                assertEquals( 2, services.size(), "Only two services for type");
            }
            services.forEach((service) -> {
                testService(service, type);
            });
        }));
    }

    /**
     * Every type has a schema for each direction it is registered for, and
     * only for those. The schema is a usable one: it is for the right draft,
     * is the one for the direction, and compiles with every {@code $ref} in it
     * resolved.
     */
    @Test
    public void testEveryTypeHasProperSchemas() {
        JsonSchemaServiceCache instance = new JsonSchemaServiceCache();
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 0);
        for (String version : JSON.VERSIONS) {
            Set<String> serverTypes = instance.getServerTypes(version);
            Set<String> clientTypes = instance.getClientTypes(version);
            for (String type : instance.getTypes(version)) {
                if (JsonTestServiceFactory.TEST.equals(type)) {
                    continue; // test fixture with an empty schema
                }
                for (JsonHttpService service : instance.getServices(type, version)) {
                    checkDirection(instance, service, type, true, serverTypes.contains(type), request);
                    checkDirection(instance, service, type, false, clientTypes.contains(type), request);
                }
            }
        }
    }

    private void checkDirection(JsonSchemaServiceCache instance, JsonHttpService service, String type,
            boolean server, boolean registered, JsonRequest request) {
        String direction = server ? "server" : "client";
        String message = "type " + type + " " + direction + " from " + service.getClass().getSimpleName();
        if (!registered) {
            JsonException ex = assertThrows(JsonException.class, () -> service.doSchema(type, server, request),
                    message + " is not registered, so has no schema");
            assertEquals(400, ex.getCode(), message);
            return;
        }
        JsonNode schema = assertDoesNotThrow(() -> service.doSchema(type, server, request), message)
                .path(JSON.DATA).path(JSON.SCHEMA);
        assertTrue(schema.isObject() && !schema.isEmpty(), message + " has a schema");
        assertEquals("https://json-schema.org/draft/2020-12/schema", schema.path("$schema").asText(), message);
        assertTrue(schema.path("$id").asText().endsWith(server ? "-server.json" : "-client.json"),
                message + " has the $id of a " + direction + " schema, not " + schema.path("$id").asText());
        // building the validator follows every $ref
        assertDoesNotThrow(() -> {
            if (server) {
                instance.getServerSchema(type, request).initializeValidators();
            } else {
                instance.getClientSchema(type, request).initializeValidators();
            }
        }, message + " compiles");
        assertFalse(schema.path("title").asText().isEmpty(), message + " has a title");
    }

    @Test
    public void testValidateClientMessageEnvelope() throws JsonException {
        JsonSchemaServiceCache instance = new JsonSchemaServiceCache();
        ObjectMapper mapper = new ObjectMapper();
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 0);
        ObjectNode get = mapper.createObjectNode().put(JSON.TYPE, JsonSensor.SENSOR);
        get.putObject(JSON.DATA).put(JSON.NAME, "IS1");
        instance.validateMessage(get, false, request);
        instance.validateMessage(mapper.createObjectNode().put(JSON.TYPE, JSON.PING), false, request);
        instance.validateMessage(mapper.createObjectNode().put(JSON.LIST, JsonSensor.SENSORS), false, request);
        instance.validateMessage(mapper.createObjectNode().put(JSON.TYPE, JSON.LIST).put(JSON.LIST, JsonSensor.SENSORS),
                false, request);
        ObjectNode noType = mapper.createObjectNode();
        noType.putObject(JSON.DATA).put(JSON.NAME, "IS1");
        assertThrows(JsonException.class, () -> instance.validateMessage(noType, false, request));
        JUnitAppender.assertWarnMessageStartsWith("Errors validating");
        JUnitAppender.assertWarnMessageStartsWith("JSON Validation Error");
        JUnitAppender.assertWarnMessageStartsWith("JSON Validation Error");
    }

    /**
     * The sensor schema refers to the shared NamedBean properties definition;
     * the rules in that definition are applied.
     */
    @Test
    public void testSharedNamedBeanProperties() throws JsonException {
        JsonSchemaServiceCache instance = new JsonSchemaServiceCache();
        ObjectMapper mapper = new ObjectMapper();
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 0);
        JsonSchema schema = instance.getServerSchema(JsonSensor.SENSOR, request);
        ObjectNode sensor = mapper.createObjectNode();
        sensor.putArray(JSON.PROPERTIES).addObject().put("color", "red");
        assertFalse(hasErrorAt(schema, sensor, "$.properties"), "property with one key");
        sensor.putArray(JSON.PROPERTIES).addObject().put("color", "red").put("size", "large");
        assertTrue(hasErrorAt(schema, sensor, "$.properties"), "property with two keys");
        sensor.putArray(JSON.PROPERTIES).addObject().put("count", 1);
        assertTrue(hasErrorAt(schema, sensor, "$.properties"), "property with a value that is not a string");
    }

    /**
     * The value of a memory is text, null, or a complete message for an idTag,
     * reporter or roster entry.
     */
    @Test
    public void testSharedNamedBeanValue() throws JsonException {
        JsonSchemaServiceCache instance = new JsonSchemaServiceCache();
        ObjectMapper mapper = new ObjectMapper();
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 0);
        JsonSchema memory = instance.getServerSchema(JsonMemory.MEMORY, request);
        assertFalse(hasErrorAt(memory, mapper.createObjectNode().put(JSON.VALUE, "text"), "$.value"), "text");
        assertFalse(hasErrorAt(memory, mapper.createObjectNode().putNull(JSON.VALUE), "$.value"), "null");
        ObjectNode notAMessage = mapper.createObjectNode();
        notAMessage.putObject(JSON.VALUE).put("notAMessage", true);
        assertTrue(hasErrorAt(memory, notAMessage, "$.value"), "an object that is not a message");
        ObjectNode wrongType = mapper.createObjectNode();
        wrongType.putObject(JSON.VALUE).put(JSON.TYPE, JsonSensor.SENSOR).putObject(JSON.DATA);
        assertTrue(hasErrorAt(memory, wrongType, "$.value"), "a message for another type");
        ObjectNode badIdTag = mapper.createObjectNode();
        badIdTag.putObject(JSON.VALUE).put(JSON.TYPE, JsonIdTag.IDTAG).putObject(JSON.DATA)
                .put("notAnIdTagProperty", true);
        assertTrue(hasErrorAt(memory, badIdTag, "$.value"), "an idTag message with data that is not valid");
    }

    /**
     * What the server sends for LocoNet slot usage is a valid message from a
     * client.
     */
    @Test
    public void testLoconetSlotUsageIsValidClientMessage() {
        JsonSchemaServiceCache instance = new JsonSchemaServiceCache();
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 0);
        ObjectNode data = new ObjectMapper().createObjectNode().put("commandStation", "DCS240")
                .put("used", 3).put("total", 120).put("free", 117);
        assertDoesNotThrow(() -> instance.validateData(JsonLoconetSlotUsage.LOCONET_SLOT_USAGE, data, true, request));
        assertDoesNotThrow(() -> instance.validateData(JsonLoconetSlotUsage.LOCONET_SLOT_USAGE, data, false, request));
    }

    /**
     * A client names a location by its Operations ids; the short form of a
     * location that the server sends is accepted as it is.
     */
    @Test
    public void testClientLocationReference() throws JsonException {
        JsonSchemaServiceCache instance = new JsonSchemaServiceCache();
        ObjectMapper mapper = new ObjectMapper();
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 0);
        for (String type : new String[] {JsonOperations.CAR, JsonOperations.ENGINE}) {
            JsonSchema schema = instance.getClientSchema(type, request);
            ObjectNode move = mapper.createObjectNode();
            ObjectNode location = move.putObject(JSON.LOCATION);
            location.put(JSON.NAME, "20").putObject(JSON.TRACK).put(JSON.NAME, "30");
            assertFalse(hasErrorAt(schema, move, "$.location"), type + " moved to a location and track");

            // what the server sends for a location can be sent back
            location.put(JSON.USERNAME, "North End").putNull(JSON.ROUTE);
            assertFalse(hasErrorAt(schema, move, "$.location"), type + " moved to the short form of a location");

            assertFalse(hasErrorAt(schema, mapper.createObjectNode().putNull(JSON.LOCATION), "$.location"),
                    type + " removed from its location");
            ObjectNode nullTrack = mapper.createObjectNode();
            nullTrack.putObject(JSON.LOCATION).put(JSON.NAME, "20").putNull(JSON.TRACK);
            assertFalse(hasErrorAt(schema, nullTrack, "$.location"), type + " moved to a location with a null track");
            assertTrue(hasErrorAt(schema, mapper.createObjectNode().set(JSON.LOCATION, mapper.createObjectNode()),
                    "$.location"), type + " moved to a location with no name");
            ObjectNode noTrackName = mapper.createObjectNode();
            noTrackName.putObject(JSON.DESTINATION).put(JSON.NAME, "20").putObject(JSON.TRACK);
            assertTrue(hasErrorAt(schema, noTrackName, "$.destination"), type + " sent to a track with no name");
            assertTrue(hasErrorAt(schema, mapper.createObjectNode().put(JSON.LOCATION, "20"), "$.location"),
                    type + " moved to a location that is not an object");
        }
    }

    private static boolean hasErrorAt(JsonSchema schema, JsonNode node, String path) {
        return schema.validate(node).stream().anyMatch(error -> error.getMessage().contains(path));
    }

    private void testService(JsonHttpService service, String type) {

        try {
            service.doSchema(type, true, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        } catch (JsonException ex) {
            Throwable cause = ex.getCause();
            assertEquals( 400, ex.getCode(),
                "Unexpected exception for type " + type + " from service " + service + "\n" +
                ex.getMessage() + (cause != null ? "\n" + cause.toString() : ""));
            assertEquals( "No messages from servers of type " + type + " are allowed.",
                ex.getMessage(),
                "Only no server exception expected for type " + type + " from service " + service);
        }

        try {
            service.doSchema(type, false, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        } catch (JsonException ex) {
            Throwable cause = ex.getCause();
            assertEquals( 400, ex.getCode(),
                "Unexpected exception for type " + type + " from service " + service + "\n" +
                    ex.getMessage() + (cause != null ? "\n" + cause.toString() : ""));
            assertEquals( "No messages from clients of type " + type + " are allowed.",
                ex.getMessage(),
                "Only no client exception expected for type " + type + " from service " + service);
        }

        // test that every service throws an expected exception
        JsonException ex = assertThrows( JsonException.class, () ->
            service.doSchema("invalid-type", true, new JsonRequest(locale, JSON.V5, JSON.GET, 0)),
            "Expected exception for type \"invalid-type\" not thrown by " + service);
        Throwable cause = ex.getCause();
        assertEquals( 500, ex.getCode(),
            "Unexpected exception for type invalid-type from service " + service + "\n" +
                ex.getMessage() + (cause != null ? "\n" + cause.toString() : ""));
        assertEquals( "Unknown object type invalid-type was requested.",
            ex.getMessage(),
            "Only unknown type exception expected for type invalid-type from service " + service);

    }

}
