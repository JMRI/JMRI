package jmri.server.json;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link JsonSchemaBundler}, using schemas held in memory.
 */
public class JsonSchemaBundlerTest {

    private static final String BASE = JsonSchemaBundler.SCHEMA_BASE + "test/";
    private static final String DRAFT = "https://json-schema.org/draft/2020-12/schema";

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, String> resources = new HashMap<>();

    private String id(String name) {
        return BASE + name + ".json";
    }

    private String schema(String name, String body) {
        String json = "{\"$schema\":\"" + DRAFT + "\",\"$id\":\"" + id(name) + "\"," + body + "}";
        resources.put(JsonSchemaBundler.RESOURCE_BASE + "test/" + name + ".json", json);
        return json;
    }

    private JsonNode bundle(String json) throws IOException {
        ClassLoader loader = new ClassLoader() {
            @Override
            public InputStream getResourceAsStream(String name) {
                String json = resources.get(name);
                return json == null ? null : new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
            }
        };
        return new JsonSchemaBundler(mapper, loader).bundle(mapper.readTree(json));
    }

    @Test
    public void testNoReferencesReturnsSchemaUnchanged() throws IOException {
        String a = schema("a", "\"type\":\"object\",\"properties\":{\"x\":{\"$ref\":\"#/$defs/x\"}},"
                + "\"$defs\":{\"x\":{\"type\":\"string\"}}");
        JsonNode original = mapper.readTree(a);
        assertEquals(original, bundle(a));
    }

    @Test
    public void testSchemaWithoutIdIsUnchanged() throws IOException {
        schema("b", "\"type\":\"string\"");
        String a = "{\"properties\":{\"x\":{\"$ref\":\"b.json\"}}}";
        assertEquals(mapper.readTree(a), bundle(a));
    }

    @Test
    public void testEmbedsReferencedSchema() throws IOException {
        schema("b", "\"type\":\"string\"");
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"b.json\"}}");
        JsonNode original = mapper.readTree(a);
        JsonNode result = bundle(a);
        assertEquals(original, mapper.readTree(a), "input is not changed");
        assertEquals("b.json", result.at("/properties/x/$ref").asText(), "$ref is left as written");
        assertEquals(1, result.get("$defs").size());
        assertEquals("string", result.at("/$defs").get(id("b")).path("type").asText());
    }

    @Test
    public void testEmbedsTransitively() throws IOException {
        schema("c", "\"type\":\"integer\"");
        schema("b", "\"properties\":{\"y\":{\"$ref\":\"c.json\"}}");
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"b.json\"}}");
        JsonNode defs = bundle(a).get("$defs");
        assertEquals(2, defs.size());
        assertTrue(defs.has(id("b")));
        assertTrue(defs.has(id("c")));
    }

    @Test
    public void testReferencesInArraysAreFound() throws IOException {
        schema("b", "\"type\":\"string\"");
        schema("c", "\"type\":\"integer\"");
        String a = schema("a", "\"anyOf\":[{\"$ref\":\"b.json\"},{\"items\":{\"$ref\":\"c.json\"}}]");
        assertEquals(2, bundle(a).get("$defs").size());
    }

    @Test
    public void testSchemaReferredToTwiceIsEmbeddedOnce() throws IOException {
        schema("c", "\"type\":\"integer\"");
        schema("b", "\"properties\":{\"y\":{\"$ref\":\"c.json\"}}");
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"b.json\"},\"z\":{\"$ref\":\"b.json\"},"
                + "\"w\":{\"$ref\":\"c.json\"}}");
        assertEquals(2, bundle(a).get("$defs").size());
    }

    @Test
    public void testSchemasThatReferToEachOtherTerminate() throws IOException {
        schema("b", "\"properties\":{\"back\":{\"$ref\":\"a.json\"}}");
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"b.json\"}}");
        JsonNode defs = bundle(a).get("$defs");
        assertEquals(1, defs.size(), "a is the root, so only b is embedded");
        assertTrue(defs.has(id("b")));
    }

    @Test
    public void testReferenceWithFragmentEmbedsWholeSchema() throws IOException {
        schema("b", "\"$defs\":{\"x\":{\"type\":\"string\"}}");
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"b.json#/$defs/x\"}}");
        assertTrue(bundle(a).get("$defs").has(id("b")));
    }

    @Test
    public void testAbsoluteReferenceIsEmbedded() throws IOException {
        schema("b", "\"type\":\"string\"");
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"" + id("b") + "\"}}");
        assertTrue(bundle(a).get("$defs").has(id("b")));
    }

    @Test
    public void testReferencesInDataAreIgnored() throws IOException {
        String a = schema("a", "\"type\":\"object\",\"default\":{\"$ref\":\"missing.json\"},"
                + "\"examples\":[{\"$ref\":\"missing.json\"}],\"enum\":[{\"$ref\":\"missing.json\"}],"
                + "\"const\":{\"$ref\":\"missing.json\"}");
        assertNull(bundle(a).get("$defs"), "no schema is embedded");
    }

    @Test
    public void testPropertyNamedLikeDataKeywordIsFollowed() throws IOException {
        schema("b", "\"type\":\"string\"");
        String a = schema("a", "\"properties\":{\"default\":{\"$ref\":\"b.json\"}}");
        assertTrue(bundle(a).get("$defs").has(id("b")));
    }

    @Test
    public void testReferencesOutsideJmriNamespaceAreLeftAlone() throws IOException {
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"" + DRAFT + "#\"}}");
        assertEquals(mapper.readTree(a), bundle(a));
    }

    @Test
    public void testExistingDefsAreKept() throws IOException {
        schema("b", "\"type\":\"string\"");
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"b.json\"},\"y\":{\"$ref\":\"#/$defs/y\"}},"
                + "\"$defs\":{\"y\":{\"type\":\"integer\"}}");
        JsonNode defs = bundle(a).get("$defs");
        assertEquals(2, defs.size());
        assertTrue(defs.has("y"));
        assertTrue(defs.has(id("b")));
    }

    @Test
    public void testMissingSchemaThrows() {
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"missing.json\"}}");
        assertThrows(IOException.class, () -> bundle(a));
    }

    @Test
    public void testSchemaWithWrongIdThrows() {
        resources.put(JsonSchemaBundler.RESOURCE_BASE + "test/b.json",
                "{\"$id\":\"" + id("other") + "\",\"type\":\"string\"}");
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"b.json\"}}");
        assertThrows(IOException.class, () -> bundle(a));
    }

    @Test
    public void testNestedIdThrows() {
        String a = schema("a", "\"properties\":{\"x\":{\"$id\":\"" + id("x") + "\",\"type\":\"string\"}}");
        assertThrows(IOException.class, () -> bundle(a));
    }

    @Test
    public void testNestedIdInReferencedSchemaThrows() {
        schema("b", "\"$defs\":{\"y\":{\"$id\":\"" + id("y") + "\",\"type\":\"string\"}}");
        String a = schema("a", "\"properties\":{\"x\":{\"$ref\":\"b.json\"}}");
        assertThrows(IOException.class, () -> bundle(a));
    }

    @Test
    public void testPropertyNamedIdIsAllowed() throws IOException {
        schema("b", "\"type\":\"string\"");
        String a = schema("a", "\"properties\":{\"$id\":{\"$ref\":\"b.json\"}}");
        assertTrue(bundle(a).get("$defs").has(id("b")));
    }

    /**
     * Check that the validator JMRI uses finds the embedded schemas by their
     * {@code $id}, and applies them, including to schemas that are embedded
     * because an embedded schema refers to them.
     */
    @Test
    public void testBundledSchemaValidates() throws IOException {
        schema("c", "\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}},"
                + "\"required\":[\"id\"],\"additionalProperties\":false");
        schema("b", "\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},"
                + "\"loc\":{\"$ref\":\"c.json\"}},\"required\":[\"name\"],\"additionalProperties\":false");
        String a = schema("a", "\"type\":\"object\",\"properties\":{\"items\":{\"type\":\"array\","
                + "\"items\":{\"$ref\":\"b.json\"}}}");
        JsonSchema validator = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                .getSchema(bundle(a), new SchemaValidatorsConfig());
        assertTrue(validator.validate(mapper.readTree("{\"items\":[{\"name\":\"n\",\"loc\":{\"id\":\"i\"}}]}"))
                .isEmpty());
        assertFalse(validator.validate(mapper.readTree("{\"items\":[{\"name\":1}]}")).isEmpty(), "type in b");
        assertFalse(validator.validate(mapper.readTree("{\"items\":[{\"name\":\"n\",\"x\":1}]}")).isEmpty(),
                "additional property in b");
        assertFalse(validator.validate(mapper.readTree("{\"items\":[{\"name\":\"n\",\"loc\":{}}]}")).isEmpty(),
                "required property in c, embedded because of b");
    }

}
