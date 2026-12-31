package jmri.server.json;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nonnull;

/**
 * Bundle the JMRI JSON schemas a schema refers to into the schema itself.
 * <p>
 * A schema can use {@code "$ref"} to refer to another JMRI schema by a path
 * relative to its own {@code "$id"}, for example {@code "car-server.json"}. A
 * client receives each schema in a {@code schema} message, so it cannot follow
 * that reference to another file. This class implements the bundling described
 * in section 9 of the JSON Schema 2020-12 core specification: every schema
 * that is referred to, directly or indirectly, is embedded in the
 * {@code "$defs"} of the schema being served, keyed by its own {@code "$id"}.
 * The {@code "$ref"} values are left as they are, because a validator finds an
 * embedded schema by its {@code "$id"}. The result is a single document that
 * does not need anything else to be validated against.
 * <p>
 * Only schemas whose {@code "$id"} is in the JMRI schema namespace
 * ({@value #SCHEMA_BASE}) are bundled; they are read from the classpath
 * under {@value #RESOURCE_BASE}. References to anything else, such as the JSON
 * Schema meta-schema, are not touched. Schemas that refer to each other in a
 * cycle are allowed; each schema is embedded once.
 * <p>
 * Each schema file has one {@code "$id"}, at its root. Every {@code "$ref"}
 * in the file is resolved against that {@code "$id"}. In JSON Schema 2020-12,
 * a subschema with its own {@code "$id"} changes the base for the references
 * in it. This class does not support that, so it rejects a nested
 * {@code "$id"}.
 */
public class JsonSchemaBundler {

    /**
     * The start of the {@code "$id"} of every JMRI JSON schema.
     */
    public static final String SCHEMA_BASE = "https://jmri.org/json/schema/" + JSON.V5 + "/";
    /**
     * The classpath location corresponding to {@link #SCHEMA_BASE}.
     */
    public static final String RESOURCE_BASE = "jmri/server/json/";

    private static final String ID = "$id";
    private static final String REF = "$ref";
    private static final String DEFS = "$defs";
    /**
     * Keywords whose values are data, not schemas; a {@code "$ref"} in them is
     * not a reference.
     */
    private static final Set<String> DATA_KEYWORDS = Set.of("enum", "const", "default", "examples");
    /**
     * Keywords whose values map names to schemas.
     */
    private static final Set<String> NAME_KEYWORDS = Set.of("properties", "patternProperties", DEFS,
            "definitions", "dependentSchemas");

    private final ObjectMapper mapper;
    private final ClassLoader loader;

    /**
     * Create a bundler.
     *
     * @param mapper the mapper to read schemas with
     * @param loader the class loader to find schemas with
     */
    public JsonSchemaBundler(@Nonnull ObjectMapper mapper, @Nonnull ClassLoader loader) {
        this.mapper = mapper;
        this.loader = loader;
    }

    /**
     * Get a schema with the JMRI schemas it refers to embedded in it. The
     * schema passed in is not changed.
     *
     * @param schema the schema to bundle
     * @return the schema passed in if it does not refer to any other JMRI
     *         schema; otherwise a copy of it with those schemas added to its
     *         {@code "$defs"}
     * @throws IOException if a schema that is referred to cannot be read, or
     *                     has an {@code "$id"} other than the one it is
     *                     referred to by, or if a schema has an
     *                     {@code "$id"} that is not at its root
     */
    @Nonnull
    public JsonNode bundle(@Nonnull JsonNode schema) throws IOException {
        String rootId = schema.path(ID).asText("");
        if (!isJmriSchema(rootId)) {
            return schema;
        }
        Map<String, JsonNode> embedded = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        seen.add(rootId);
        collect(schema, URI.create(rootId), false, seen, embedded);
        if (embedded.isEmpty()) {
            return schema;
        }
        ObjectNode result = schema.deepCopy();
        JsonNode existing = result.get(DEFS);
        ObjectNode defs = existing instanceof ObjectNode ? (ObjectNode) existing : result.putObject(DEFS);
        embedded.forEach(defs::set);
        return result;
    }

    private void collect(JsonNode node, URI base, boolean nested, Set<String> seen,
            Map<String, JsonNode> embedded) throws IOException {
        if (node.isObject()) {
            if (nested && node.has(ID)) {
                throw new IOException("Schema " + base + " has a nested $id \"" + node.get(ID).asText()
                        + "\", which is not supported");
            }
            JsonNode ref = node.get(REF);
            if (ref != null && ref.isTextual() && !ref.asText().startsWith("#")) {
                embed(ref.asText(), base, seen, embedded);
            }
            for (Map.Entry<String, JsonNode> field : node.properties()) {
                if (NAME_KEYWORDS.contains(field.getKey())) {
                    // the keys are names, so a property can be named "default"
                    for (JsonNode child : field.getValue()) {
                        collect(child, base, true, seen, embedded);
                    }
                } else if (!DATA_KEYWORDS.contains(field.getKey())) {
                    collect(field.getValue(), base, true, seen, embedded);
                }
            }
        } else {
            for (JsonNode child : node) {
                collect(child, base, true, seen, embedded);
            }
        }
    }

    private void embed(String ref, URI base, Set<String> seen, Map<String, JsonNode> embedded)
            throws IOException {
        String id;
        try {
            URI target = base.resolve(ref);
            id = new URI(target.getScheme(), target.getSchemeSpecificPart(), null).toString();
        } catch (URISyntaxException | IllegalArgumentException ex) {
            throw new IOException("Unable to resolve $ref \"" + ref + "\" against " + base, ex);
        }
        if (!isJmriSchema(id) || !seen.add(id)) {
            return;
        }
        JsonNode schema = read(id);
        if (!id.equals(schema.path(ID).asText())) {
            throw new IOException("Schema " + id + " has $id \"" + schema.path(ID).asText() + "\"");
        }
        embedded.put(id, schema);
        collect(schema, URI.create(id), false, seen, embedded);
    }

    private JsonNode read(String id) throws IOException {
        String path = RESOURCE_BASE + id.substring(SCHEMA_BASE.length());
        try (InputStream stream = loader.getResourceAsStream(path)) {
            if (stream == null) {
                throw new FileNotFoundException("No schema " + path + " for " + id);
            }
            return mapper.readTree(stream);
        }
    }

    private static boolean isJmriSchema(String id) {
        return id.startsWith(SCHEMA_BASE);
    }
}
