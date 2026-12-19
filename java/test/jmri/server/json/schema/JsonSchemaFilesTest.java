package jmri.server.json.schema;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import jmri.server.json.JsonSchemaBundler;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Check every JSON schema file in JMRI, whether or not a message type uses it,
 * so that a file that was copied from another and not finished is found.
 */
public class JsonSchemaFilesTest {

    private static final String DRAFT = "https://json-schema.org/draft/2020-12/schema";
    private static final String SERVER = "-server.json";
    private static final String CLIENT = "-client.json";

    private final ObjectMapper mapper = new ObjectMapper();
    /** The schema files, keyed by their path relative to jmri/server/json. */
    private final Map<String, JsonNode> files = new TreeMap<>();

    @BeforeEach
    public void setUp() throws IOException, URISyntaxException {
        JUnitUtil.setUp();
        Path root = Path.of(JsonSchemaServiceCache.class.getResource("/jmri/server/json/schema-map.json").toURI())
                .getParent();
        // only possible when running from a directory of classes, not a jar
        assumeTrue(Files.isDirectory(root), "JSON schemas are not in a directory");
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths.filter(p -> p.toString().endsWith(".json"))::iterator) {
                String name = root.relativize(path).toString().replace('\\', '/');
                // the map of schema URLs to local files and the JSON Schema
                // meta-schema are not JMRI schemas
                if (!name.equals("schema-map.json") && !name.equals("schema/json-schema.draft2020-12.json")) {
                    files.put(name, mapper.readTree(path.toFile()));
                }
            }
        }
        assertFalse(files.isEmpty(), "Found JSON schemas");
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    /**
     * Every file declares the draft it is written for and an {@code $id} that
     * matches where it is, and no two files share an {@code $id}. Every message
     * schema is titled for its own file.
     */
    @Test
    public void testSchemaFilesAreConsistent() {
        Map<String, String> ids = new HashMap<>();
        files.forEach((name, schema) -> {
            assertEquals(DRAFT, schema.path("$schema").asText(), name + " $schema must be the draft that JMRI uses");
            String id = schema.path("$id").asText();
            assertEquals(JsonSchemaBundler.SCHEMA_BASE + name, id, name + " $id must match the path of the file");
            assertNull(ids.put(id, name), name + " has the same $id as " + ids.get(id));
            if (name.endsWith(SERVER) || name.endsWith(CLIENT)) {
                String stem = name.substring(name.lastIndexOf('/') + 1, name.length() - ".json".length());
                // the schemas for the messages themselves are named json-server and json-client
                String expected = stem.startsWith("json-") ? "jmri-json-" + stem.substring("json-".length())
                        : "jmri-json-" + stem;
                assertEquals(expected + "-message", schema.path("title").asText(),
                        name + " title must match the name of the file");
                assertTrue(schema.hasNonNull("description"), name + " needs a description");
            }
        });
    }

    /**
     * Every definition in {@code $defs} has a type. Without one, a schema that
     * refers to the definition accepts a string or a number where it expects an
     * object.
     */
    @Test
    public void testDefinitionsHaveTypes() {
        files.forEach((name, schema) -> schema.path("$defs").fields().forEachRemaining(definition ->
            assertTrue(definition.getValue().hasNonNull("type"),
                    name + " definition " + definition.getKey()
                            + " needs a type, since a $ref to it accepts any value without one")));
    }

    /**
     * Every {@code $ref} in every file can be followed, once the schemas it
     * refers to are bundled into the file.
     */
    @Test
    public void testSchemaFilesResolveTheirReferences() throws IOException {
        JsonSchemaBundler bundler = new JsonSchemaBundler(mapper, getClass().getClassLoader());
        // map the meta-schema to the copy in JMRI, as JsonSchemaServiceCache does
        Map<String, String> mappings = new HashMap<>();
        try (InputStream stream = getClass().getResourceAsStream("/jmri/server/json/schema-map.json")) {
            for (JsonNode mapping : mapper.readTree(stream)) {
                mappings.put(mapping.get("publicURL").asText(), mapping.get("localURL").asText());
            }
        }
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012,
                builder -> builder.schemaMappers(mappers -> mappers.mappings(mappings)));
        for (Map.Entry<String, JsonNode> entry : files.entrySet()) {
            JsonSchema schema = assertDoesNotThrow(
                    () -> factory.getSchema(bundler.bundle(entry.getValue()), new SchemaValidatorsConfig()),
                    entry.getKey() + " has a $ref that does not lead to a schema or a definition");
            assertDoesNotThrow(schema::initializeValidators,
                    entry.getKey() + " has a $ref that does not lead to a schema or a definition");
        }
    }

}
