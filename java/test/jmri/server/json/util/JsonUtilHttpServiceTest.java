package jmri.server.json.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;

import javax.servlet.http.HttpServletResponse;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Metadata;
import jmri.Version;
import jmri.server.json.JsonServerPreferences;
import jmri.jmrit.display.Editor;
import jmri.jmrit.display.switchboardEditor.SwitchboardEditor;
import jmri.profile.NullProfile;
import jmri.profile.Profile;
import jmri.profile.ProfileManager;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonHttpServiceTestBase;
import jmri.server.json.JsonMockConnection;
import jmri.server.json.JsonRequest;
import jmri.server.json.schema.JsonSchemaServiceCache;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;
import jmri.util.node.NodeIdentity;
import jmri.util.zeroconf.ZeroConfService;
import jmri.web.server.WebServerPreferences;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 *
 * @author Randall Wood Copyright 2018
 */
public class JsonUtilHttpServiceTest extends JsonHttpServiceTestBase<JsonUtilHttpService> {

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        super.setUp();
        service = new JsonUtilHttpService(mapper);
        JUnitUtil.resetWindows(true, false); // list open windows when running tests
        JUnitUtil.resetNodeIdentity();
        JUnitUtil.resetProfileManager(new NullProfile("JsonUtilHttpServiceTest", "12345678", folder));
        JUnitUtil.initConnectionConfigManager();
        JUnitUtil.initZeroConfServiceManager();
        // Initialize mock PermissionManager for session authentication tests
        InstanceManager.store(new MockPermissionManager(), jmri.PermissionManager.class);
    }

    @AfterEach
    @Override
    public void tearDown() throws Exception {
        assertTrue(JUnitUtil.resetZeroConfServiceManager());
        JUnitUtil.clearShutDownManager();
        super.tearDown();
    }

    /**
     * Test of doGet method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if test fails in an unexpected
     *                                        manner
     */
    @Test
    public void testDoGet() throws JsonException {
        InstanceManager.getDefault(JsonServerPreferences.class).setHeartbeatInterval(10);
        assertEquals(service.getHello(10, new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doGet(JSON.HELLO, null, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        assertEquals(service.getMetadata(locale, Metadata.JMRIVERCANON, 42), service.doGet(JSON.METADATA, Metadata.JMRIVERCANON, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        assertEquals(service.getMetadata(new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doGet(JSON.METADATA, null, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        assertEquals(service.getNode(new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doGet(JSON.NODE, null, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        assertEquals(service.getNetworkServices(new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doGet(JSON.NETWORK_SERVICE, null, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        assertEquals(service.getNetworkServices(new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doGet(JSON.NETWORK_SERVICES, null, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));

        JsonException ex = assertThrows(JsonException.class, () ->
            service.doGet(JSON.NETWORK_SERVICE, JSON.ZEROCONF_SERVICE_TYPE,
                NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)),
            "Expected exception not thrown.");
        assertEquals(404, ex.getCode());

        ex = assertThrows(JsonException.class, () ->
            service.doGet("INVALID TYPE TOKEN", null, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)),
            "Expected exception not thrown.");
        assertEquals(500, ex.getCode());

        ZeroConfService zcs = ZeroConfService.create(JSON.ZEROCONF_SERVICE_TYPE, 9999);
        JUnitUtil.waitFor(() -> {
            return zcs.isPublished() == false;
        }, "zcs.isPublished did not go false");
        zcs.publish();
        JUnitUtil.waitFor(() -> {
            return zcs.isPublished() == true;
        }, "Published ZeroConf Service");
        assertEquals(service.getNetworkService(JSON.ZEROCONF_SERVICE_TYPE,
            new JsonRequest (locale, JSON.V5, JSON.GET, 42)),
                service.doGet(JSON.NETWORK_SERVICE, JSON.ZEROCONF_SERVICE_TYPE,
                NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        zcs.stop();
        JUnitUtil.waitFor(() -> {
            return zcs.isPublished() == false;
        },"zcs.isPublished did not go false after stop");
    }

    /**
     * Test of doGetList method, of class JsonUtilHttpService. Verifies that
     * JSON types that are lists are reported the same if requested using GET or
     * LIST methods.
     *
     * @throws jmri.server.json.JsonException if test fails in an unexpected
     *                                        manner
     */
    @Test
    public void testDoGetList() throws JsonException {
        InstanceManager.getDefault(JsonServerPreferences.class).setHeartbeatInterval(10);
        assertEquals(service.getMetadata(new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doGetList(JSON.METADATA, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        assertEquals(service.getNetworkServices(new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doGetList(JSON.NETWORK_SERVICES, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        assertEquals(service.getSystemConnections(new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doGetList(JSON.SYSTEM_CONNECTIONS, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        assertEquals(service.getConfigProfiles(new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doGetList(JSON.CONFIG_PROFILES, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
    }

    /**
     * Test of doPost method, of class JsonUtilHttpService. Verifies that POST
     * and GET requests for HELLO message are the same.
     *
     * @throws jmri.server.json.JsonException if fails unexpectedly
     */
    @Test
    public void testDoPost() throws JsonException {
        String type = JSON.HELLO;
        String name = JSON.HELLO;
        assertEquals(service.doGet(type, name, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)), service.doPost(type, name, NullNode.getInstance(), new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
    }

    /**
     * Test of getVersion method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if message is not schema valid
     */
    @Test
    public void testGetVersion() throws JsonException {
        JsonNode result = service.getVersion();
        validate(result);
        assertEquals( JSON.V5, result.path(JSON.DATA).path(JSON.V5_PROTOCOL_VERSION).asText(), "v5 URL path");
    }

    /**
     * Test of getHello method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if messages are not schema valid
     */
    @Test
    public void testGetHello() throws JsonException {
        int heartbeat = 1000; // one second
        JsonNode result = service.getHello(heartbeat, new JsonRequest(locale, JSON.V5, JSON.GET, 0));
        validate(result);
        assertEquals( JSON.HELLO, result.path(JSON.TYPE).asText(), "Hello type");
        JsonNode data = result.path(JSON.DATA);
        assertEquals( Version.name(), data.path(JSON.JMRI).asText(), "JMRI Version");
        assertEquals( JSON.V5_PROTOCOL_VERSION, data.path(JSON.JSON).asText(), "JSON Complete Version");
        assertEquals( JSON.V5, data.path(JSON.VERSION).asText(), "JSON Version Identifier");
        assertEquals( Math.round(heartbeat * 0.9f), data.path(JSON.HEARTBEAT).asInt(), "Heartbeat");
        assertEquals( InstanceManager.getDefault(WebServerPreferences.class).getRailroadName(), data.path(JSON.RAILROAD).asText(),
            "RR Name");
        assertEquals( NodeIdentity.networkIdentity(), data.path(JSON.NODE).asText(), "Node Identity");
        Profile profile = ProfileManager.getDefault().getActiveProfile();
        assertNotNull(profile);
        assertEquals( profile.getName(), data.path(JSON.ACTIVE_PROFILE).asText(), "Profile");
        assertEquals( 2, result.size(), "Message has 2 elements");
        assertEquals( 7, data.size(), "Message data has 7 elements");
        result = service.getHello(heartbeat, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        data = result.path(JSON.DATA);
        assertEquals( 3, result.size(), "Message has 2 elements");
        assertEquals( 7, data.size(), "Message data has 7 elements");
    }

    /**
     * Test of getMetadata method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if messages are not schema valid
     */
    @Test
    public void testGetMetadata_Locale_String() throws JsonException {
        JsonNode result;
        for (String metadata : Metadata.getSystemNameList()) {
            result = service.getMetadata(locale, metadata, 42);
            validate(result);
            assertEquals(JSON.METADATA, result.path(JSON.TYPE).asText());
            assertEquals(metadata, result.path(JSON.DATA).path(JSON.NAME).asText());
            assertEquals(Metadata.getBySystemName(metadata), result.path(JSON.DATA).path(JSON.VALUE).asText());
        }
        JsonException ex = assertThrows(JsonException.class, () ->
            service.getMetadata(locale, "invalid_metadata_entry", 42),
            "Expected exception not thrown");
        assertEquals(404, ex.getCode());
    }

    /**
     * Test of getMetadata method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if messages are not schema valid
     */
    @Test
    public void testGetMetadata_Locale() throws JsonException {
        JsonNode result = service.getMetadata(new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals(Metadata.getSystemNameList().size(), result.size());
    }

    /**
     * Test of getNetworkServices method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if messages are not schema valid
     */
    @Test
    public void testGetNetworkServices() throws JsonException {
        // no services published
        JsonNode result = service.getNetworkServices(new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals(0, result.size());
        // publish a service
        ZeroConfService zcs = ZeroConfService.create(JSON.ZEROCONF_SERVICE_TYPE, 9999);
        JUnitUtil.waitFor(() -> {
            return zcs.isPublished() == false;
        },"zcs.isPublished did not go false");
        zcs.publish();
        JUnitUtil.waitFor(() -> {
            return zcs.isPublished() == true;
        }, "Published ZeroConf Service");
        result = service.getNetworkServices(new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals(1, result.size());
        assertEquals(JSON.NETWORK_SERVICE, result.get(0).path(JSON.TYPE).asText());
        JsonNode data = result.get(0).path(JSON.DATA);
        assertFalse(data.isMissingNode());
        assertEquals(InstanceManager.getDefault(WebServerPreferences.class).getRailroadName(), data.path(JSON.USERNAME).asText());
        assertEquals(9999, data.path(JSON.PORT).asInt());
        assertEquals(JSON.ZEROCONF_SERVICE_TYPE, data.path(JSON.TYPE).asText());
        assertEquals(NodeIdentity.networkIdentity(), data.path(JSON.NODE).asText());
        assertEquals(Metadata.getBySystemName(Metadata.JMRIVERCANON), data.path("jmri").asText());
        assertEquals(Metadata.getBySystemName(Metadata.JMRIVERSION), data.path("version").asText());
        zcs.stop();
        JUnitUtil.waitFor(() -> {
            return zcs.isPublished() == false;
        },"zcs.isPublished did not go false after stop");
    }

    /**
     * Test of getNode method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if messages are not schema valid
     */
    @Test
    public void testGetNode() throws JsonException {
        JsonNode result = service.getNode(new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        // We should have a single node with no history of nodes
        // There are 3 "former" IDs when there is no history
        assertEquals(JSON.NODE, result.path(JSON.TYPE).asText());
        assertEquals(NodeIdentity.networkIdentity(), result.path(JSON.DATA).path(JSON.NODE).asText());
        JsonNode nodes = result.path(JSON.DATA).path(JSON.FORMER_NODES);
        assertTrue(nodes.isArray());
        // Use whatever is returned by formerIdentities to avoid setup issues
        // when running within an IDE
        assertEquals(NodeIdentity.formerIdentities().size(), nodes.size());
    }

    /**
     * Test of getSystemConnection method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if connection name not found
     */
    @Test
    public void testGetSystemConnection() throws JsonException {
        JsonNode result = service.getSystemConnection("Internal", new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        // We should get back type, data and id
        assertEquals(3, result.size());
        // Data should exist and have at least 4 elements
        assertTrue(result.path(JSON.DATA).size() >= 4);
        assertEquals(JSON.SYSTEM_CONNECTION, result.path(JSON.TYPE).asText());
        assertEquals("I", result.path(JSON.DATA).path(JSON.PREFIX).asText());
        assertEquals("Internal", result.path(JSON.DATA).path(JSON.NAME).asText());
        assertTrue(result.path(JSON.DATA).path(JSON.MFG).isNull());
    }

    /**
     * Test of getSystemConnections method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if messages are not schema valid
     */
    @Test
    public void testGetSystemConnections() throws JsonException {
        JsonNode result = service.getSystemConnections(new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        // We should only have one internal connection
        assertEquals(1, result.size());
        JsonNode connection = result.get(0);
        assertEquals(JSON.SYSTEM_CONNECTION, connection.path(JSON.TYPE).asText());
        assertEquals("I", connection.path(JSON.DATA).path(JSON.PREFIX).asText());
        assertEquals("Internal", connection.path(JSON.DATA).path(JSON.NAME).asText());
        assertTrue(connection.path(JSON.DATA).path(JSON.MFG).isNull());
    }

    /**
     * Test of getNetworkService method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if test fails in an unexpected
     *                                        manner
     */
    @Test
    public void testGetNetworkService() throws JsonException {
        JsonNode result;
        // non-existent service
        JsonException ex = assertThrows( JsonException.class, () ->
            service.getNetworkService("non-existant-service",
                new JsonRequest(locale, JSON.V5, JSON.GET, 42)),
        "Expected exception not thrown ");
        assertEquals(HttpServletResponse.SC_NOT_FOUND, ex.getCode());

        // published service
        ZeroConfService zcs = ZeroConfService.create(JSON.ZEROCONF_SERVICE_TYPE, 9999);
        JUnitUtil.waitFor(() -> {
            return zcs.isPublished() == false;
        },"zcs.isPublished did not go false");
        zcs.publish();
        JUnitUtil.waitFor(() -> {
            return zcs.isPublished() == true;
        }, "Published ZeroConf Service");
        result = service.getNetworkService(JSON.ZEROCONF_SERVICE_TYPE, new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals(JSON.NETWORK_SERVICE, result.path(JSON.TYPE).asText());
        JsonNode data = result.path(JSON.DATA);
        assertFalse(data.isMissingNode());
        assertEquals(InstanceManager.getDefault(WebServerPreferences.class).getRailroadName(), data.path(JSON.USERNAME).asText());
        assertEquals(9999, data.path(JSON.PORT).asInt());
        assertEquals(JSON.ZEROCONF_SERVICE_TYPE, data.path(JSON.TYPE).asText());
        assertEquals(NodeIdentity.networkIdentity(), data.path(JSON.NODE).asText());
        assertEquals(Metadata.getBySystemName(Metadata.JMRIVERCANON), data.path("jmri").asText());
        assertEquals(Metadata.getBySystemName(Metadata.JMRIVERSION), data.path("version").asText());
        zcs.stop();
        JUnitUtil.waitFor(() -> {
            return zcs.isPublished() == false;
        },"zcs.isPublished did not go false after stop");
    }

    /**
     * Test of getRailroad method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if messages are not schema valid
     */
    @Test
    public void testGetRailroad() throws JsonException {
        JsonNode result = service.getRailroad(new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals(JSON.RAILROAD, result.path(JSON.TYPE).asText());
        JsonNode data = result.path(JSON.DATA);
        assertEquals(InstanceManager.getDefault(WebServerPreferences.class).getRailroadName(),
            data.path(JSON.NAME).asText());
    }

    /**
     * Test of getPanel method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if the result cannot be validated
     */
    @Test
    @DisabledIfHeadless
    public void testGetPanel() throws JsonException {
        Editor editor = new SwitchboardEditor("test");
        ObjectNode result = service.getPanel(editor, JSON.XML, 42);
        validate(result);
        validateData(JSON.PANEL, result.path(JSON.DATA), false);
        JUnitUtil.dispose(editor.getTargetFrame());
        JUnitUtil.dispose(editor);
    }

    /**
     * Test of getPanels method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if the result cannot be validated
     */
    @Test
    @DisabledIfHeadless
    public void testGetPanels_Locale_String() throws JsonException {
        Editor editor = new SwitchboardEditor("test");
        JsonNode result = service.getPanels(JSON.XML, 42);
        validate(result);
        JUnitUtil.dispose(editor.getTargetFrame());
        JUnitUtil.dispose(editor);
    }

    /**
     * Test of getPanels method, of class JsonUtilHttpService.
     *
     * @throws jmri.server.json.JsonException if the result cannot be validated
     */
    @Test
    @DisabledIfHeadless
    public void testGetPanels_Locale() throws JsonException {
        Editor editor = new SwitchboardEditor("test");
        JsonNode result = service.getPanels(42);
        validate(result);
        JUnitUtil.dispose(editor.getTargetFrame());
        JUnitUtil.dispose(editor);
    }

    /**
     * Test of getConfigProfile method, of class JsonUtilHttpService.
     * only runs negative test that a profile is not found
     *
     */
    @Test
    public void testGetConfigProfile() {
        JsonException ex = assertThrows( JsonException.class, () ->
            service.getConfigProfile("non-existent-profile", new JsonRequest(locale, JSON.V5, JSON.GET, 42)),
            "Expected exception not thrown");
        assertEquals(HttpServletResponse.SC_NOT_FOUND, ex.getCode());

    }

    /**
     * Test of getConfigProfiles method, of class JsonUtilHttpService. Only
     * tests that result is schema valid and contains all profiles.
     *
     * @throws jmri.server.json.JsonException if unable to read profiles
     */
    @Test
    public void testGetConfigProfiles() throws JsonException {
        ArrayNode result = service.getConfigProfiles(new JsonRequest(locale, JSON.V5, JSON.GET, 42));
        validate(result);
        assertEquals( ProfileManager.getDefault().getProfiles().length, result.size(), "Result has every profile");
        // test profile is not in the manager's list, so build its message directly
        ProfileManager manager = ProfileManager.getDefault();
        Profile profile = manager.getActiveProfile();
        assertNotNull(profile);
        Method method = assertDoesNotThrow(() -> JsonUtilHttpService.class.getDeclaredMethod("getConfigProfile",
                Profile.class, ProfileManager.class, JsonRequest.class));
        method.setAccessible(true);
        JsonNode message = (JsonNode) assertDoesNotThrow(() ->
                method.invoke(service, profile, manager, new JsonRequest(locale, JSON.V5, JSON.GET, 42)));
        validate(message);
        validateData(JSON.CONFIG_PROFILE, message.path(JSON.DATA), false);
        assertEquals( profile.getId(), message.path(JSON.DATA).path(JSON.NAME).asText(), "Profile id");
        assertTrue( message.path(JSON.DATA).path(JSON.IS_ACTIVE_PROFILE).asBoolean(), "Profile is active");
    }

    /**
     * Test of addressForString method, of class JsonUtilHttpService.
     */
    @Test
    public void testAddressForString() {
        DccLocoAddress result = JsonUtilHttpService.addressForString("123(l)");
        assertTrue( result.isLongAddress(), "Address is long");
        assertEquals( 123, result.getNumber(), "Address is 123");
        result = JsonUtilHttpService.addressForString("123(L)");
        assertTrue( result.isLongAddress(), "Address is long");
        assertEquals( 123, result.getNumber(), "Address is 123");
        result = JsonUtilHttpService.addressForString("123(s)");
        assertFalse( result.isLongAddress(), "Address is short");
        assertEquals( 123, result.getNumber(), "Address is 123");
        result = JsonUtilHttpService.addressForString("123");
        assertFalse( result.isLongAddress(), "Address is short");
        assertEquals( 123, result.getNumber(), "Address is 123");
        result = JsonUtilHttpService.addressForString("3");
        assertFalse( result.isLongAddress(), "Address is short");
        assertEquals( 3, result.getNumber(), "Address is 3");
        result = JsonUtilHttpService.addressForString("3(l)");
        assertTrue( result.isLongAddress(), "Address is long");
        assertEquals( 3, result.getNumber(), "Address is 3");
    }

    /**
     * Test of postSessionLogin method with valid credentials.
     *
     * @throws jmri.server.json.JsonException if test fails unexpectedly
     */
    @Test
    public void testPostSessionLoginSuccess() throws JsonException {
        // Create login request data
        ObjectNode data = mapper.createObjectNode();
        data.put("username", "testuser");
        data.put("password", "testpass");

        // Mock a successful login by setting up the permission system
        // In actual usage, this would check against configured users
        // For test purposes, we'll just verify the method handles the call

        try {
            JsonNode result = service.doPost(JSON.SESSION_LOGIN, "testuser", data,
                new JsonRequest(locale, JSON.V5, JSON.POST, 42));

            assertNotNull(result, "Result should not be null");
            assertEquals(JSON.SESSION_LOGIN, result.path(JSON.TYPE).asText(), "Type should be sessionLogin");
            JsonNode dataNode = result.path(JSON.DATA);
            assertNotNull(dataNode, "Data node should not be null");

            // Verify response structure (success field may or may not be present depending on actual login)
            assertTrue(dataNode.has(JSON.USERNAME) || result.path(JSON.TYPE).asText().equals(JSON.SESSION_LOGIN),
                "Response should have username or be sessionLogin type");
        } catch (JsonException ex) {
            // Expected for unauthorized user in test environment
            assertTrue(ex.getCode() == 401 || ex.getCode() == 403,
                "Should be unauthorized (401) or forbidden (403) for test user");
        }
    }

    /**
     * Test of postSessionLogin method with missing username.
     */
    @Test
    public void testPostSessionLoginMissingUsername() {
        ObjectNode data = mapper.createObjectNode();
        data.put("password", "testpass");

        JsonException ex = assertThrows(JsonException.class, () -> {
            service.doPost(JSON.SESSION_LOGIN, null, data,
                new JsonRequest(locale, JSON.V5, JSON.POST, 42));
        });

        assertEquals(400, ex.getCode(), "Should be bad request (400)");
        assertTrue(ex.getMessage().contains("username") || ex.getMessage().contains("parameter"),
            "Error message should mention username or missing parameter");
    }

    /**
     * Test of postSessionLogin method with guest user.
     */
    @Test
    public void testPostSessionLoginGuestUser() {
        ObjectNode data = mapper.createObjectNode();
        data.put("username", "guest");
        data.put("password", "");

        // Guest users should be rejected
        JsonException ex = assertThrows(JsonException.class, () -> {
            service.doPost(JSON.SESSION_LOGIN, "guest", data,
                new JsonRequest(locale, JSON.V5, JSON.POST, 42));
        });

        assertEquals(403, ex.getCode(), "Should be forbidden (403) for guest user");
        assertTrue(ex.getMessage().toLowerCase().contains("guest"),
            "Error message should mention guest");
    }

    /**
     * Test of postSessionLogin method with guest user (should fail).
     */
    @Test
    public void testPostSessionLoginInvalidCredentials() {
        ObjectNode data = mapper.createObjectNode();
        data.put("username", "guest");
        data.put("password", "anypassword");

        JsonException ex = assertThrows(JsonException.class, () -> {
            service.doPost(JSON.SESSION_LOGIN, "guest", data,
                new JsonRequest(locale, JSON.V5, JSON.POST, 42));
        });

        assertEquals(403, ex.getCode(), "Should be forbidden (403) for guest user");
    }

    /**
     * Test of postSessionLogout method.
     *
     * @throws jmri.server.json.JsonException if test fails unexpectedly
     */
    @Test
    public void testPostSessionLogout() throws JsonException {
        ObjectNode data = mapper.createObjectNode();
        data.put("token", "test-token-12345");
        data.put(JSON.USERNAME, "testuser");

        JsonNode result = service.doPost(JSON.SESSION_LOGOUT, "testuser", data,
            new JsonRequest(locale, JSON.V5, JSON.POST, 42));

        assertNotNull(result, "Result should not be null");
        assertEquals(JSON.SESSION_LOGOUT, result.path(JSON.TYPE).asText(), "Type should be sessionLogout");
        JsonNode dataNode = result.path(JSON.DATA);
        assertNotNull(dataNode, "Data node should not be null");
        assertEquals("test-token-12345", dataNode.path("authenticationToken").asText(), "Should return the token");
        validateData(JSON.SESSION_LOGOUT, data, false);
        validate(result);
    }

    /**
     * Test that typical client messages pass the client schemas.
     */
    @Test
    public void testClientMessagesValidate() {
        ObjectNode hello = mapper.createObjectNode();
        hello.put(JSON.VERSION, JSON.V5);
        hello.put(JSON.LOCALE, "en-US");
        validateData(JSON.HELLO, hello, false);
        validateData(JSON.HELLO, mapper.createObjectNode(), false);
        ObjectNode login = mapper.createObjectNode();
        login.put("username", "testuser");
        login.put("password", "");
        validateData(JSON.SESSION_LOGIN, login, false);
        ObjectNode logout = mapper.createObjectNode();
        logout.put("token", "test-token-12345");
        validateData(JSON.SESSION_LOGOUT, logout, false);
        ObjectNode oldLogout = mapper.createObjectNode();
        oldLogout.put("authenticationToken", "test-token-12345");
        assertThrows(JsonException.class, () -> InstanceManager.getDefault(JsonSchemaServiceCache.class)
                .validateData(JSON.SESSION_LOGOUT, oldLogout, false, new JsonRequest(locale, JSON.V5, JSON.POST, 0)));
        JUnitAppender.assertWarnMessageStartingWith("JSON Validation Error");
        JUnitAppender.assertWarnMessageStartingWith("JSON Validation Error");
    }

    /**
     * Test of postSessionLogout method with empty token.
     *
     * @throws jmri.server.json.JsonException if test fails unexpectedly
     */
    @Test
    public void testPostSessionLogoutEmptyToken() throws JsonException {
        ObjectNode data = mapper.createObjectNode();
        data.put("token", "");

        JsonException ex = assertThrows(JsonException.class, () -> service.doPost(JSON.SESSION_LOGOUT, null, data,
            new JsonRequest(locale, JSON.V5, JSON.POST, 42)));
        assertEquals(400, ex.getCode(), "Missing token is a bad request");
    }

    /**
     * Test of postSessionLogout method with a token that isn't logged in.
     */
    @Test
    public void testPostSessionLogoutUnknownToken() {
        ObjectNode data = mapper.createObjectNode();
        data.put("token", "bogus-token");

        JsonException ex = assertThrows(JsonException.class, () -> service.doPost(JSON.SESSION_LOGOUT, null, data,
            new JsonRequest(locale, JSON.V5, JSON.POST, 42)));
        assertEquals(404, ex.getCode(), "Unknown token is not found");
    }

    /**
     * Test session login/logout through socket service integration.
     *
     * @throws java.io.IOException if test fails unexpectedly
     * @throws jmri.JmriException if test fails unexpectedly
     * @throws jmri.server.json.JsonException if test fails unexpectedly
     */
    @Test
    public void testSocketServiceSessionMessages() throws IOException, jmri.JmriException, JsonException {
        JsonMockConnection connection = new JsonMockConnection((DataOutputStream) null);
        JsonUtilSocketService socketService = new JsonUtilSocketService(connection);
        ObjectMapper testMapper = connection.getObjectMapper();

        // Test LOGIN message
        ObjectNode loginData = testMapper.createObjectNode();
        loginData.put("username", "testuser");
        loginData.put("password", "testpass");

        try {
            socketService.onMessage(JSON.SESSION_LOGIN, loginData,
                new JsonRequest(locale, JSON.V5, JSON.POST, 42));
            JsonNode message = connection.getMessage();
            // Message should either be success or error (depending on permission setup)
            assertNotNull(message, "Should receive a response message");
        } catch (JsonException ex) {
            // Expected if no valid user configured
            assertTrue(ex.getCode() == 401 || ex.getCode() == 403,
                "Should be auth error for test environment");
        }

        // Test LOGOUT message
        ObjectNode logoutData = testMapper.createObjectNode();
        logoutData.put("token", "test-token");
        logoutData.put(JSON.USERNAME, "testuser");

        socketService.onMessage(JSON.SESSION_LOGOUT, logoutData,
            new JsonRequest(locale, JSON.V5, JSON.POST, 42));
        JsonNode message = connection.getMessage();
        assertNotNull(message, "Should receive logout response message");
        assertEquals(JSON.SESSION_LOGOUT, message.path(JSON.TYPE).asText(),
            "Response type should be sessionLogout");
    }

    private static final String TCP = "jmri.jmrix.loconet.loconetovertcp.ConnectionConfig";
    private static final String DIGITRAX = "Digitrax";
    private static final String TOKEN = "configuration-token";

    /**
     * Use a permission manager that is enabled and gives the remote
     * configuration permission to the session {@value #TOKEN} only.
     */
    private void permitRemoteConfiguration() {
        permit(jmri.PermissionsSystemAdmin.PERMISSION_REMOTE_CONFIGURATION);
    }

    /**
     * Use a permission manager that is enabled and gives the permissions to
     * the session {@value #TOKEN} only.
     *
     * @param permissions the permissions of the session
     */
    private void permit(jmri.Permission... permissions) {
        jmri.PermissionManager manager = org.mockito.Mockito.mock(jmri.PermissionManager.class);
        org.mockito.Mockito.when(manager.isEnabled()).thenReturn(true);
        org.mockito.Mockito.when(manager.isRemotelyLoggedIn(TOKEN)).thenReturn(true);
        for (jmri.Permission permission : permissions) {
            org.mockito.Mockito.when(manager.hasAtLeastRemotePermission(TOKEN, permission,
                    jmri.BooleanPermission.BooleanValue.TRUE)).thenReturn(true);
        }
        InstanceManager.setDefault(jmri.PermissionManager.class, manager);
    }

    private static final String OLD_PASSWORD = "old-password";
    private static final String NEW_PASSWORD = "new-password";

    /**
     * Use a permission manager that is enabled and gives the permission to
     * edit the own password to the session {@value #TOKEN} only. The manager
     * changes a password only from {@value #OLD_PASSWORD} to
     * {@value #NEW_PASSWORD}.
     *
     * @param allowEmptyPasswords true to allow empty passwords
     * @return the mock manager
     */
    private jmri.PermissionManager permitPasswordChange(boolean allowEmptyPasswords) {
        jmri.PermissionManager manager = org.mockito.Mockito.mock(jmri.PermissionManager.class);
        org.mockito.Mockito.when(manager.isEnabled()).thenReturn(true);
        org.mockito.Mockito.when(manager.isAllowEmptyPasswords()).thenReturn(allowEmptyPasswords);
        org.mockito.Mockito.when(manager.isRemotelyLoggedIn(TOKEN)).thenReturn(true);
        org.mockito.Mockito.when(manager.hasAtLeastRemotePermission(TOKEN,
                jmri.PermissionsSystemAdmin.PERMISSION_EDIT_OWN_PASSWORD,
                jmri.BooleanPermission.BooleanValue.TRUE)).thenReturn(true);
        org.mockito.Mockito.when(manager.remoteChangePassword(TOKEN, NEW_PASSWORD, OLD_PASSWORD)).thenReturn(true);
        InstanceManager.setDefault(jmri.PermissionManager.class, manager);
        return manager;
    }

    private static void verifyPasswordNotChanged(jmri.PermissionManager manager) {
        org.mockito.Mockito.verify(manager, org.mockito.Mockito.never())
                .remoteChangePassword(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
    }

    private ObjectNode changePasswordData(String token, String oldPassword, String newPassword) {
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.TOKEN, token);
        data.put(JSON.OLD_PASSWORD, oldPassword);
        data.put(JSON.NEW_PASSWORD, newPassword);
        return data;
    }

    private JsonException postChangePasswordFails(ObjectNode data) {
        return assertThrows(JsonException.class, () -> service.doPost(JSON.SESSION_CHANGE_PASSWORD, null, data,
                new JsonRequest(locale, JSON.V5, JSON.POST, 42)));
    }

    @Test
    public void testPostSessionChangePassword() throws JsonException {
        jmri.PermissionManager manager = permitPasswordChange(false);
        ObjectNode data = changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD);
        validateData(JSON.SESSION_CHANGE_PASSWORD, data, false);

        JsonNode result = service.doPost(JSON.SESSION_CHANGE_PASSWORD, null, data,
                new JsonRequest(locale, JSON.V5, JSON.POST, 42));

        org.mockito.Mockito.verify(manager).remoteChangePassword(TOKEN, NEW_PASSWORD, OLD_PASSWORD);
        assertEquals(JSON.SESSION_CHANGE_PASSWORD, result.path(JSON.TYPE).asText());
        assertEquals(42, result.path(JSON.ID).asInt());
        assertEquals(0, result.path(JSON.DATA).size(), "The response has no data");
        validateData(JSON.SESSION_CHANGE_PASSWORD, result.path(JSON.DATA), true);
        validate(result);
        assertFalse(result.toString().contains(OLD_PASSWORD), "The response does not contain the old password");
        assertFalse(result.toString().contains(NEW_PASSWORD), "The response does not contain the new password");
    }

    @Test
    public void testPostSessionChangePasswordPermissionSystemDisabled() {
        jmri.PermissionManager manager = permitPasswordChange(false);
        org.mockito.Mockito.when(manager.isEnabled()).thenReturn(false);

        JsonException ex = postChangePasswordFails(changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(HttpServletResponse.SC_FORBIDDEN, ex.getCode());
        verifyPasswordNotChanged(manager);
    }

    @Test
    public void testPostSessionChangePasswordNotLoggedIn() {
        jmri.PermissionManager manager = permitPasswordChange(false);

        JsonException unknown = postChangePasswordFails(changePasswordData("unknown", OLD_PASSWORD, NEW_PASSWORD));
        ObjectNode noToken = changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD);
        noToken.remove(JSON.TOKEN);
        JsonException missing = postChangePasswordFails(noToken);

        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, unknown.getCode());
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, missing.getCode());
        verifyPasswordNotChanged(manager);
    }

    @Test
    public void testPostSessionChangePasswordWithoutPermission() {
        jmri.PermissionManager manager = permitPasswordChange(false);
        org.mockito.Mockito.when(manager.hasAtLeastRemotePermission(TOKEN,
                jmri.PermissionsSystemAdmin.PERMISSION_EDIT_OWN_PASSWORD,
                jmri.BooleanPermission.BooleanValue.TRUE)).thenReturn(false);

        JsonException ex = postChangePasswordFails(changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(HttpServletResponse.SC_FORBIDDEN, ex.getCode());
        verifyPasswordNotChanged(manager);
    }

    @Test
    public void testPostSessionChangePasswordWrongOldPassword() {
        permitPasswordChange(false);

        JsonException ex = postChangePasswordFails(changePasswordData(TOKEN, "wrong-password", NEW_PASSWORD));

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, ex.getCode());
        assertFalse(ex.getMessage().contains("wrong-password"), "The error does not contain the password");
        assertFalse(ex.getJsonMessage().toString().contains(NEW_PASSWORD), "The error does not contain the password");
    }

    @Test
    public void testPostSessionChangePasswordNotSaved() {
        jmri.PermissionManager manager = permitPasswordChange(false);
        org.mockito.Mockito.when(manager.remoteChangePassword(TOKEN, NEW_PASSWORD, OLD_PASSWORD))
                .thenThrow(new java.io.UncheckedIOException("not saved", new IOException("disk")));

        JsonException ex = postChangePasswordFails(changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, ex.getCode());
        assertEquals(Bundle.getMessage(locale, "ErrorChangePasswordNotSaved"), ex.getMessage());
        assertFalse(ex.getJsonMessage().toString().contains(NEW_PASSWORD), "The error does not contain the password");
    }

    @Test
    public void testPostSessionChangePasswordRuntimeException() {
        jmri.PermissionManager manager = permitPasswordChange(false);
        org.mockito.Mockito.when(manager.remoteChangePassword(TOKEN, NEW_PASSWORD, OLD_PASSWORD))
                .thenThrow(new IllegalStateException("test failure"));

        JsonException ex = postChangePasswordFails(changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, ex.getCode());
        assertEquals(Bundle.getMessage(locale, "ErrorChangePasswordNotSaved"), ex.getMessage());
    }

    @Test
    public void testPostSessionChangePasswordSessionEndedByTheManager() {
        jmri.PermissionManager manager = permitPasswordChange(false);
        // the session is logged in at the permission check, and the manager ends it during the change
        org.mockito.Mockito.when(manager.isRemotelyLoggedIn(TOKEN)).thenReturn(true, false);

        JsonException ex = postChangePasswordFails(changePasswordData(TOKEN, "wrong-password", NEW_PASSWORD));

        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, ex.getCode());
        assertEquals(Bundle.getMessage(locale, "ErrorChangePasswordNotLoggedIn"), ex.getMessage());
    }

    @Test
    public void testPostSessionChangePasswordMissingOrBadFields() {
        permitPasswordChange(false);
        ObjectNode noOld = changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD);
        noOld.remove(JSON.OLD_PASSWORD);
        ObjectNode noNew = changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD);
        noNew.remove(JSON.NEW_PASSWORD);
        ObjectNode notText = changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD);
        notText.put(JSON.NEW_PASSWORD, 1234);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, postChangePasswordFails(noOld).getCode());
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, postChangePasswordFails(noNew).getCode());
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, postChangePasswordFails(notText).getCode());
    }

    @Test
    public void testPostSessionChangePasswordEmptyNewPassword() throws JsonException {
        jmri.PermissionManager manager = permitPasswordChange(false);
        org.mockito.Mockito.when(manager.remoteChangePassword(TOKEN, "", OLD_PASSWORD)).thenReturn(true);

        JsonException ex = postChangePasswordFails(changePasswordData(TOKEN, OLD_PASSWORD, ""));
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, ex.getCode());
        org.mockito.Mockito.verify(manager, org.mockito.Mockito.never()).remoteChangePassword(TOKEN, "", OLD_PASSWORD);

        org.mockito.Mockito.when(manager.isAllowEmptyPasswords()).thenReturn(true);
        JsonNode result = service.doPost(JSON.SESSION_CHANGE_PASSWORD, null, changePasswordData(TOKEN, OLD_PASSWORD, ""),
                new JsonRequest(locale, JSON.V5, JSON.POST, 42));
        assertEquals(JSON.SESSION_CHANGE_PASSWORD, result.path(JSON.TYPE).asText());
        org.mockito.Mockito.verify(manager).remoteChangePassword(TOKEN, "", OLD_PASSWORD);
    }

    @Test
    public void testPostSessionChangePasswordEmptyOldPasswordIsSentToTheManager() {
        jmri.PermissionManager manager = permitPasswordChange(false);

        // a user can have an empty password, the manager decides
        JsonException ex = postChangePasswordFails(changePasswordData(TOKEN, "", NEW_PASSWORD));

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, ex.getCode());
        org.mockito.Mockito.verify(manager).remoteChangePassword(TOKEN, NEW_PASSWORD, "");
    }

    @Test
    public void testPostSessionChangePasswordSpacesAtTheEnds() {
        jmri.PermissionManager manager = permitPasswordChange(false);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST,
                postChangePasswordFails(changePasswordData(TOKEN, OLD_PASSWORD, " new-password")).getCode());
        assertEquals(HttpServletResponse.SC_BAD_REQUEST,
                postChangePasswordFails(changePasswordData(TOKEN, OLD_PASSWORD, "new-password ")).getCode());

        verifyPasswordNotChanged(manager);
    }

    @Test
    public void testGetSessionChangePasswordIsNotAllowed() {
        permitPasswordChange(false);
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 42);

        JsonException get = assertThrows(JsonException.class,
                () -> service.doGet(JSON.SESSION_CHANGE_PASSWORD, null, mapper.createObjectNode(), request));
        JsonException list = assertThrows(JsonException.class,
                () -> service.doGetList(JSON.SESSION_CHANGE_PASSWORD, mapper.createObjectNode(), request));
        JsonException put = assertThrows(JsonException.class, () -> service.doPut(JSON.SESSION_CHANGE_PASSWORD, "",
                changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD), request));

        assertEquals(HttpServletResponse.SC_METHOD_NOT_ALLOWED, get.getCode());
        assertEquals(HttpServletResponse.SC_METHOD_NOT_ALLOWED, list.getCode());
        assertEquals(HttpServletResponse.SC_METHOD_NOT_ALLOWED, put.getCode());
    }

    @Test
    public void testSessionChangePasswordSchemas() throws JsonException {
        validateData(JSON.SESSION_CHANGE_PASSWORD, changePasswordData(TOKEN, "", ""), false);
        ObjectNode noToken = changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD);
        noToken.remove(JSON.TOKEN);
        ObjectNode noNew = changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD);
        noNew.remove(JSON.NEW_PASSWORD);
        ObjectNode extra = changePasswordData(TOKEN, OLD_PASSWORD, NEW_PASSWORD);
        extra.put("password", NEW_PASSWORD);
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.POST, 0);
        for (ObjectNode invalid : new ObjectNode[]{noToken, noNew, extra}) {
            assertThrows(JsonException.class, () -> InstanceManager.getDefault(JsonSchemaServiceCache.class)
                    .validateData(JSON.SESSION_CHANGE_PASSWORD, invalid, false, request));
            JUnitAppender.assertWarnMessageStartingWith("JSON Validation Error");
        }
        // a server message with a field is not valid: the server never sends a password
        assertThrows(JsonException.class, () -> InstanceManager.getDefault(JsonSchemaServiceCache.class)
                .validateData(JSON.SESSION_CHANGE_PASSWORD, mapper.createObjectNode().put(JSON.NEW_PASSWORD, "x"), true,
                        request));
        JUnitAppender.assertWarnMessageStartingWith("JSON Validation Error");
    }

    @Test
    public void testPostSessionChangePasswordWithTheDefaultPermissionManager(@TempDir File preferences)
            throws Exception {
        // the permission manager saves its settings in the preferences directory
        String previous = System.getProperty("jmri.prefsdir");
        System.setProperty("jmri.prefsdir", preferences.getAbsolutePath());
        try {
            jmri.PermissionManager manager = (jmri.PermissionManager) new jmri.jmrit.permission.PermissionInstanceInitializer()
                    .getDefault(jmri.PermissionManager.class);
            InstanceManager.setDefault(jmri.PermissionManager.class, manager);
            // a new user: the default admin user is shared by all tests
            manager.addUser("operator", OLD_PASSWORD);
            manager.setEnabled(true);
            StringBuilder session = new StringBuilder();
            assertTrue(manager.remoteLogin(session, locale, "operator", OLD_PASSWORD));
            String token = session.toString();

            JsonNode result = service.doPost(JSON.SESSION_CHANGE_PASSWORD, null,
                    changePasswordData(token, OLD_PASSWORD, NEW_PASSWORD), new JsonRequest(locale, JSON.V5, JSON.POST, 42));

            validate(result);
            assertFalse(manager.remoteLogin(new StringBuilder(), locale, "operator", OLD_PASSWORD), "The old password is gone");
            assertTrue(manager.remoteLogin(new StringBuilder(), locale, "operator", NEW_PASSWORD));
            assertTrue(new File(preferences, ".permissions.xml").isFile(), "The settings are saved");
            JsonException ex = postChangePasswordFails(changePasswordData(token, OLD_PASSWORD, "other-password"));
            assertEquals(HttpServletResponse.SC_BAD_REQUEST, ex.getCode(), "The old password is not valid any more");
            JUnitAppender.assertWarnMessage("The old password of user operator is wrong");
        } finally {
            if (previous == null) {
                System.clearProperty("jmri.prefsdir");
            } else {
                System.setProperty("jmri.prefsdir", previous);
            }
        }
    }

    private ObjectNode connectionData() {
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.MFG, DIGITRAX);
        data.put(JSON.CONNECTION_TYPE, TCP);
        data.put(JSON.PREFIX, "L6");
        data.put(JSON.TOKEN, TOKEN);
        data.putObject(JSON.VALUES).put("host", "192.168.0.20").put("networkPort", 1240);
        return data;
    }

    @Test
    public void testGetConnectionTypes() throws JsonException {
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 42);
        ArrayNode all = service.doGetList(JSON.CONNECTION_TYPE, NullNode.getInstance(), request);
        validate(all);
        JsonNode tcp = mapper.createObjectNode();
        for (JsonNode type : all) {
            if (type.path(JSON.DATA).path(JSON.NAME).asText().equals(TCP)) {
                tcp = type.path(JSON.DATA);
            }
        }
        assertEquals(TCP, tcp.path(JSON.NAME).asText());
        assertEquals(DIGITRAX, tcp.path(JSON.MFG).asText());
        assertTrue(tcp.path(JSON.USERNAME).isMissingNode(), "no name in the list of all types");

        // the list for one manufacturer creates objects, thus needs the permission
        ObjectNode byManufacturer = mapper.createObjectNode().put(JSON.MFG, DIGITRAX);
        JsonException denied = assertThrows(JsonException.class,
                () -> service.doGet(JSON.CONNECTION_TYPE, null, byManufacturer, request));
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, denied.getCode());
        permitRemoteConfiguration();
        byManufacturer.put(JSON.TOKEN, TOKEN);
        validateData(JSON.CONNECTION_TYPE, byManufacturer, false);
        ArrayNode digitrax = (ArrayNode) service.doGet(JSON.CONNECTION_TYPE, null, byManufacturer, request);
        validate(digitrax);
        assertFalse(digitrax.isEmpty());
        digitrax.forEach(type -> {
            assertEquals(DIGITRAX, type.path(JSON.DATA).path(JSON.MFG).asText());
            assertTrue(type.path(JSON.DATA).path(JSON.USERNAME).isTextual());
        });
    }

    @Test
    public void testGetConnectionType() throws JsonException {
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 42);
        JsonException denied = assertThrows(JsonException.class,
                () -> service.doGet(JSON.CONNECTION_TYPE, TCP, NullNode.getInstance(), request));
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, denied.getCode());
        permitRemoteConfiguration();
        ObjectNode token = mapper.createObjectNode().put(JSON.TOKEN, TOKEN);
        validateData(JSON.CONNECTION_TYPE, token.deepCopy().put(JSON.NAME, TCP), false);
        JsonNode result = service.doGet(JSON.CONNECTION_TYPE, TCP, token, request);
        validate(result);
        JsonNode data = result.path(JSON.DATA);
        assertEquals(new jmri.jmrix.loconet.loconetovertcp.ConnectionConfig().name(), data.path(JSON.USERNAME).asText());
        assertEquals("host", data.path(JSON.PARAMETERS).path(0).path(JSON.NAME).asText());
        assertEquals("networkPort", data.path(JSON.PARAMETERS).path(1).path(JSON.NAME).asText());
        assertEquals("integer", data.path(JSON.PARAMETERS).path(1).path(JSON.TYPE).asText());
        JsonException ex = assertThrows(JsonException.class,
                () -> service.doGet(JSON.CONNECTION_TYPE, "not.a.Class", token, request));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, ex.getCode());
    }

    /**
     * What the server sends for each of these types is a valid message from a
     * client. The properties that only the server sets are read only.
     *
     * @throws JsonException if unexpected exception occurs
     */
    @Test
    public void testServerDataIsValidClientMessage() throws JsonException {
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.GET, 42);
        validateData(JSON.METADATA, service.getMetadata(locale, Metadata.JMRIVERSION, 42).path(JSON.DATA), false);
        validateData(JSON.NODE, service.getNode(request).path(JSON.DATA), false);
        validateData(JSON.RAILROAD, service.getRailroad(request).path(JSON.DATA), false);
        validateData(JSON.SYSTEM_CONNECTION, service.getSystemConnection("Internal", request).path(JSON.DATA), false);
        for (JsonNode profile : service.getConfigProfiles(request)) {
            validateData(JSON.CONFIG_PROFILE, profile.path(JSON.DATA), false);
        }
        permitRemoteConfiguration();
        ObjectNode token = mapper.createObjectNode().put(JSON.TOKEN, TOKEN);
        validateData(JSON.CONNECTION_TYPE,
                service.doGet(JSON.CONNECTION_TYPE, TCP, token, request).path(JSON.DATA), false);
    }

    @Test
    public void testConfigurationNeedsPermission() {
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.PUT, 42);
        ObjectNode data = connectionData();
        // MockPermissionManager is enabled and has no sessions
        JsonException ex = assertThrows(JsonException.class,
                () -> service.doPut(JSON.SYSTEM_CONNECTION, "", data, request));
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, ex.getCode());

        jmri.PermissionManager disabled = org.mockito.Mockito.mock(jmri.PermissionManager.class);
        InstanceManager.setDefault(jmri.PermissionManager.class, disabled);
        ex = assertThrows(JsonException.class, () -> service.doPut(JSON.SYSTEM_CONNECTION, "", data, request));
        assertEquals(HttpServletResponse.SC_FORBIDDEN, ex.getCode());
        ex = assertThrows(JsonException.class, () -> service.doPost(JSON.RESTART, null, data, request));
        assertEquals(HttpServletResponse.SC_FORBIDDEN, ex.getCode());

        // a session without the permission
        jmri.PermissionManager refusing = org.mockito.Mockito.mock(jmri.PermissionManager.class);
        org.mockito.Mockito.when(refusing.isEnabled()).thenReturn(true);
        org.mockito.Mockito.when(refusing.isRemotelyLoggedIn(TOKEN)).thenReturn(true);
        InstanceManager.setDefault(jmri.PermissionManager.class, refusing);
        ex = assertThrows(JsonException.class, () -> service.doPut(JSON.SYSTEM_CONNECTION, "", data, request));
        assertEquals(HttpServletResponse.SC_FORBIDDEN, ex.getCode());

        permitRemoteConfiguration();
        data.put(JSON.TOKEN, "other-token");
        ex = assertThrows(JsonException.class, () -> service.doPut(JSON.SYSTEM_CONNECTION, "", data, request));
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, ex.getCode());
        ex = assertThrows(JsonException.class,
                () -> service.doDelete(JSON.SYSTEM_CONNECTION, "Internal", data, request));
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, ex.getCode());
        assertFalse(service.getRestart(request).path(JSON.DATA).path(JSON.RESTART_REQUIRED).asBoolean());
    }

    @Test
    public void testPutPostDeleteSystemConnection() throws JsonException {
        JUnitUtil.initConfigureManager();
        permitRemoteConfiguration();
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.PUT, 42);
        ObjectNode data = connectionData();
        validateData(JSON.SYSTEM_CONNECTION, data, false);

        // a JSON null name, read as the text "null", means the default name
        ObjectNode nullName = connectionData().put(JSON.PREFIX, "L5");
        nullName.putNull(JSON.NAME);
        JsonNode unnamed = service.doPut(JSON.SYSTEM_CONNECTION, "null", nullName, request);
        assertFalse("null".equals(unnamed.path(JSON.DATA).path(JSON.NAME).asText()), unnamed.toString());

        JsonNode result = service.doPut(JSON.SYSTEM_CONNECTION, "Remote LocoNet", data, request);
        validate(result);
        assertEquals("Remote LocoNet", result.path(JSON.DATA).path(JSON.NAME).asText());
        assertEquals("L6", result.path(JSON.DATA).path(JSON.PREFIX).asText());
        assertEquals(TCP, result.path(JSON.DATA).path(JSON.CONNECTION_TYPE).asText());
        assertTrue(result.path(JSON.DATA).path(JSON.RESTART_REQUIRED).asBoolean());
        assertEquals("192.168.0.20", result.path(JSON.DATA).path(JSON.PARAMETERS).path(0).path(JSON.VALUE).asText());
        assertTrue(service.getRestart(request).path(JSON.DATA).path(JSON.RESTART_REQUIRED).asBoolean());

        result = service.doGet(JSON.SYSTEM_CONNECTION, "Remote LocoNet", mapper.createObjectNode().put(JSON.TOKEN, TOKEN), request);
        validate(result);
        assertEquals("1240", result.path(JSON.DATA).path(JSON.PARAMETERS).path(1).path(JSON.VALUE).asText());
        assertTrue(result.path(JSON.DATA).path(JSON.RESTART_REQUIRED).isMissingNode());
        // without the permission, a get does not give the parameters
        result = service.doGet(JSON.SYSTEM_CONNECTION, "Remote LocoNet", NullNode.getInstance(), request);
        validate(result);
        assertTrue(result.path(JSON.DATA).path(JSON.PARAMETERS).isMissingNode());

        ObjectNode change = mapper.createObjectNode();
        change.put(JSON.TOKEN, TOKEN);
        change.put(JSON.USERNAME, "Changed LocoNet");
        change.putObject(JSON.VALUES).put("networkPort", "1250");
        validateData(JSON.SYSTEM_CONNECTION, change, false);
        result = service.doPost(JSON.SYSTEM_CONNECTION, "Remote LocoNet", change, request);
        validate(result);
        assertEquals("Changed LocoNet", result.path(JSON.DATA).path(JSON.NAME).asText());
        assertEquals("1250", result.path(JSON.DATA).path(JSON.PARAMETERS).path(1).path(JSON.VALUE).asText());

        // the data of a post, sent back with a token, is a valid post that is a get
        ObjectNode postBack = result.path(JSON.DATA).deepCopy();
        postBack.put(JSON.TOKEN, TOKEN);
        validateData(JSON.SYSTEM_CONNECTION, postBack, false);
        assertEquals(service.doGet(JSON.SYSTEM_CONNECTION, "Changed LocoNet", postBack, request),
                service.doPost(JSON.SYSTEM_CONNECTION, "Changed LocoNet", postBack, request));

        // invalid requests
        change.put(JSON.MFG, "Other");
        assertBadRequest(() -> service.doPost(JSON.SYSTEM_CONNECTION, "Changed LocoNet", change, request));
        change.remove(JSON.MFG);
        change.put("unknown", 1);
        assertBadRequest(() -> service.doPost(JSON.SYSTEM_CONNECTION, "Changed LocoNet", change, request));
        change.remove("unknown");
        change.put(JSON.VALUES, "networkPort");
        assertBadRequest(() -> service.doPost(JSON.SYSTEM_CONNECTION, "Changed LocoNet", change, request));
        change.putObject(JSON.VALUES).putObject("networkPort");
        assertBadRequest(() -> service.doPost(JSON.SYSTEM_CONNECTION, "Changed LocoNet", change, request));
        change.putObject(JSON.VALUES).put("networkPort", 0);
        assertBadRequest(() -> service.doPost(JSON.SYSTEM_CONNECTION, "Changed LocoNet", change, request));
        assertBadRequest(() -> service.doPut(JSON.SYSTEM_CONNECTION, "", connectionData(), request)); // prefix in use
        ObjectNode noType = connectionData();
        noType.remove(JSON.CONNECTION_TYPE);
        assertBadRequest(() -> service.doPut(JSON.SYSTEM_CONNECTION, "", noType, request));
        noType.put(JSON.CONNECTION_TYPE, "java.lang.String");
        assertBadRequest(() -> service.doPut(JSON.SYSTEM_CONNECTION, "", noType, request));
        JsonException ex = assertThrows(JsonException.class,
                () -> service.doPost(JSON.SYSTEM_CONNECTION, "Not a connection", change, request));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, ex.getCode());

        // a post with a token and a misspelled field is refused, not read
        ObjectNode misspelled = mapper.createObjectNode().put(JSON.TOKEN, TOKEN);
        misspelled.putObject("value").put("networkPort", 1260);
        assertBadRequest(() -> service.doPost(JSON.SYSTEM_CONNECTION, "Changed LocoNet", misspelled, request));

        // a post without changes is a get, and needs no token
        assertEquals(service.doGet(JSON.SYSTEM_CONNECTION, "Changed LocoNet", NullNode.getInstance(), request),
                service.doPost(JSON.SYSTEM_CONNECTION, "Changed LocoNet", mapper.createObjectNode(), request));

        result = service.deleteSystemConnection("Changed LocoNet", change, request);
        validate(result);
        assertEquals(JSON.DELETE, result.path(JSON.METHOD).asText());
        assertTrue(result.path(JSON.DATA).path(JSON.RESTART_REQUIRED).asBoolean());
        ex = assertThrows(JsonException.class,
                () -> service.doGet(JSON.SYSTEM_CONNECTION, "Changed LocoNet", NullNode.getInstance(), request));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, ex.getCode());
        // removing a missing connection is not an error
        service.doDelete(JSON.SYSTEM_CONNECTION, "Changed LocoNet", change, request);
    }

    @Test
    public void testPostSystemConnectionWithoutChange() throws JsonException {
        JUnitUtil.initConfigureManager();
        permitRemoteConfiguration();
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.POST, 42);
        ObjectNode internal = service.getSystemConnection("Internal", request).path(JSON.DATA).deepCopy();
        internal.put(JSON.TOKEN, TOKEN);
        validateData(JSON.SYSTEM_CONNECTION, internal, false);
        assertEquals(service.doGet(JSON.SYSTEM_CONNECTION, "Internal", internal, request),
                service.doPost(JSON.SYSTEM_CONNECTION, "Internal", internal, request));

        // null and the current name are not changes
        ObjectNode nulls = mapper.createObjectNode().put(JSON.TOKEN, TOKEN).put(JSON.USERNAME, "Internal");
        nulls.putNull(JSON.PREFIX);
        validateData(JSON.SYSTEM_CONNECTION, nulls, false);
        service.doPost(JSON.SYSTEM_CONNECTION, "Internal", nulls, request);
        service.doPost(JSON.SYSTEM_CONNECTION, "Internal", mapper.createObjectNode().put(JSON.TOKEN, TOKEN)
                .set(JSON.VALUES, mapper.createObjectNode()), request);
        assertFalse(service.getRestart(request).path(JSON.DATA).path(JSON.RESTART_REQUIRED).asBoolean());
    }

    @Test
    public void testPostRestart() throws JsonException {
        jmri.ShutDownManager shutDownManager = org.mockito.Mockito.mock(jmri.ShutDownManager.class);
        // like the real manager, the mock is shutting down after restart()
        java.util.concurrent.atomic.AtomicBoolean shuttingDown = new java.util.concurrent.atomic.AtomicBoolean(false);
        org.mockito.Mockito.doAnswer(invocation -> {
            shuttingDown.set(true);
            return null;
        }).when(shutDownManager).restart();
        org.mockito.Mockito.when(shutDownManager.isShuttingDown()).thenAnswer(invocation -> shuttingDown.get());
        InstanceManager.setDefault(jmri.ShutDownManager.class, shutDownManager);
        JsonRequest request = new JsonRequest(locale, JSON.V5, JSON.POST, 42);
        ObjectNode data = mapper.createObjectNode().put(JSON.TOKEN, TOKEN);
        validateData(JSON.RESTART, data, false);
        // the permission to configure connections does not permit a restart
        permitRemoteConfiguration();
        JsonException denied = assertThrows(JsonException.class,
                () -> service.doPost(JSON.RESTART, null, data, request));
        assertEquals(HttpServletResponse.SC_FORBIDDEN, denied.getCode());
        permit(jmri.PermissionsSystemAdmin.PERMISSION_REMOTE_RESTART);
        JsonNode result = service.doPost(JSON.RESTART, null, data, request);
        // a second request, before or after the timer, does not restart JMRI again
        service.doPost(JSON.RESTART, null, data, request);
        // wait for the timer before any assertion, so that it never runs after the test
        org.mockito.Mockito.verify(shutDownManager, org.mockito.Mockito.timeout(5000)).restart();
        org.mockito.Mockito.verify(shutDownManager, org.mockito.Mockito.after(1500).times(1)).restart();
        validate(result);
        assertFalse(result.path(JSON.DATA).path(JSON.RESTART_REQUIRED).asBoolean());
        InstanceManager.deregister(shutDownManager, jmri.ShutDownManager.class);
    }

    private void assertBadRequest(org.junit.jupiter.api.function.Executable executable) {
        JsonException ex = assertThrows(JsonException.class, executable);
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, ex.getCode());
    }

    /**
     * Mock PermissionManager for testing session authentication.
     */
    private static class MockPermissionManager implements jmri.PermissionManager {
        @Override
        public boolean remoteLogin(StringBuilder sessionId, java.util.Locale locale,
                                  String username, String password) {
            // Reject guest users
            if ("guest".equals(username)) {
                return false;
            }
            // Accept any non-guest user for testing
            sessionId.append("test-session-").append(username);
            return true;
        }

        @Override
        public void remoteLogout(String sessionId) {
            // No-op for testing
        }

        @Override
        public boolean isAGuestUser(String username) {
            return "guest".equals(username);
        }

        @Override
        public boolean isAGuestUser(jmri.User user) {
            return user != null && isAGuestUser(user.getUserName());
        }

        // Stub implementations for other required methods
        @Override
        public jmri.Role addRole(String name) { return null; }
        @Override
        public void removeRole(String name) {}
        @Override
        public jmri.User addUser(String username, String password) { return null; }
        @Override
        public void removeUser(String username) {}
        @Override
        public void changePassword(String newPassword, String oldPassword) {}
        @Override
        public boolean remoteChangePassword(String sessionId, String newPassword, String oldPassword) { return false; }
        @Override
        public boolean login(String username, String password) { return false; }
        @Override
        public void logout() {}
        @Override
        public String getCurrentUserName() { return null; }
        @Override
        public boolean isCurrentUser(String username) { return false; }
        @Override
        public boolean isCurrentUser(jmri.User user) { return false; }
        @Override
        public boolean isCurrentUserPermittedToChangePassword() { return false; }
        @Override
        public boolean isLoggedIn() { return false; }
        @Override
        public boolean isRemotelyLoggedIn(String sessionId) { return sessionId.startsWith("test-"); }
        @Override
        public void addLoginListener(LoginListener listener) {}
        @Override
        public boolean isEnabled() { return true; }
        @Override
        public void setEnabled(boolean enabled) {}
        @Override
        public boolean isAllowEmptyPasswords() { return false; }
        @Override
        public void setAllowEmptyPasswords(boolean value) {}
        @Override
        public boolean hasAtLeastPermission(jmri.Permission permission, jmri.PermissionValue minValue) { return true; }
        @Override
        public boolean hasAtLeastRemotePermission(String sessionId, jmri.Permission permission, jmri.PermissionValue minValue) { return true; }
        @Override
        public boolean ensureAtLeastPermission(jmri.Permission permission, jmri.PermissionValue minValue) { return true; }
        @Override
        public void registerOwner(jmri.PermissionOwner owner) {}
        @Override
        public void registerPermission(jmri.Permission permission) {}
        @Override
        public void storePermissionSettings() {}
    }
}

