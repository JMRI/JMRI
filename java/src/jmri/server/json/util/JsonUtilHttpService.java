package jmri.server.json.util;

import static jmri.server.json.JSON.CONTROL_PANEL;
import static jmri.server.json.JSON.LAYOUT_PANEL;
import static jmri.server.json.JSON.NAME;
import static jmri.server.json.JSON.PANEL;
import static jmri.server.json.JSON.PANEL_PANEL;
import static jmri.server.json.JSON.SWITCHBOARD_PANEL;
import static jmri.server.json.JSON.TYPE;
import static jmri.server.json.JSON.URL;
import static jmri.server.json.JSON.USERNAME;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TimerTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.servlet.http.HttpServletResponse;
import javax.swing.JFrame;

import jmri.BooleanPermission;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Metadata;
import jmri.Permission;
import jmri.PermissionManager;
import jmri.PermissionsSystemAdmin;
import jmri.ShutDownManager;
import jmri.server.json.JsonServerPreferences;
import jmri.jmrit.display.Editor;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.display.controlPanelEditor.ControlPanelEditor;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.switchboardEditor.SwitchboardEditor;
import jmri.jmrix.ConnectionConfig;
import jmri.jmrix.ConnectionConfigManager;
import jmri.jmrix.ConnectionConfigurator;
import jmri.SystemConnectionMemo;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.profile.Profile;
import jmri.profile.ProfileManager;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonHttpService;
import jmri.server.json.JsonRequest;
import jmri.util.ThreadingUtil;
import jmri.util.TimerUtil;
import jmri.util.node.NodeIdentity;
import jmri.util.zeroconf.ZeroConfService;
import jmri.util.zeroconf.ZeroConfServiceManager;
import jmri.web.server.WebServerPreferences;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author Randall Wood Copyright 2016, 2017, 2018
 */
public class JsonUtilHttpService extends JsonHttpService {

    private static final String RESOURCE_PATH = "jmri/server/json/util/";
    /** True while a restart that a client requested waits for its timer. */
    private static final AtomicBoolean RESTART_SCHEDULED = new AtomicBoolean(false);
    private static final Logger log = LoggerFactory.getLogger(JsonUtilHttpService.class);

    public JsonUtilHttpService(ObjectMapper mapper) {
        super(mapper);
    }

    @Override
    // use @CheckForNull to override @Nonnull specified in superclass
    public JsonNode doGet(String type, @CheckForNull String name, JsonNode data, JsonRequest request)
            throws JsonException {
        switch (type) {
            case JSON.HELLO:
                return this.getHello(
                        InstanceManager.getDefault(JsonServerPreferences.class).getHeartbeatInterval(), request);
            case JSON.METADATA:
                if (name == null) {
                    return this.getMetadata(request);
                }
                return this.getMetadata(request.locale, name, request.id);
            case JSON.NETWORK_SERVICE:
            case JSON.NETWORK_SERVICES:
                if (name == null) {
                    return this.getNetworkServices(request.locale, request.id);
                }
                return this.getNetworkService(name, request);
            case JSON.NODE:
                return this.getNode(request);
            case JSON.PANEL:
            case JSON.PANELS:
                if (name == null) {
                    return this.getPanels(request.id);
                }
                return this.getPanel(request.locale, name, request.id);
            case JSON.RAILROAD:
                return this.getRailroad(request);
            case JSON.SYSTEM_CONNECTION:
            case JSON.SYSTEM_CONNECTIONS:
                if (name == null) {
                    return this.getSystemConnections(request);
                }
                return this.getSystemConnection(name, data, request);
            case JSON.CONNECTION_TYPE:
            case JSON.CONNECTION_TYPES:
                if (name == null) {
                    return this.getConnectionTypes(data, request);
                }
                return this.getConnectionType(name, data, request);
            case JSON.RESTART:
                return this.getRestart(request);
            case JSON.CONFIG_PROFILE:
            case JSON.CONFIG_PROFILES:
                if (name == null) {
                    return this.getConfigProfiles(request);
                }
                return this.getConfigProfile(name, request);
            case JSON.VERSION:
                return this.getVersion();
            case JSON.SESSION_CHANGE_PASSWORD:
                // a password must not be in the URL of a GET
                throw new JsonException(HttpServletResponse.SC_METHOD_NOT_ALLOWED,
                        Bundle.getMessage(request.locale, "GetNotAllowed", type), request.id);
            default:
                throw new JsonException(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                        Bundle.getMessage(request.locale, JsonException.ERROR_UNKNOWN_TYPE, type), request.id);
        }
    }

    @Override
    public ArrayNode doGetList(String type, JsonNode data, JsonRequest request) throws JsonException {
        switch (type) {
            case JSON.METADATA:
                return this.getMetadata(request);
            case JSON.NETWORK_SERVICE:
            case JSON.NETWORK_SERVICES:
                return this.getNetworkServices(request);
            case JSON.PANEL:
            case JSON.PANELS:
                return this.getPanels(request.id);
            case JSON.SYSTEM_CONNECTION:
            case JSON.SYSTEM_CONNECTIONS:
                return this.getSystemConnections(request);
            case JSON.CONNECTION_TYPE:
            case JSON.CONNECTION_TYPES:
                return this.getConnectionTypes(data, request);
            case JSON.CONFIG_PROFILE:
            case JSON.CONFIG_PROFILES:
                return this.getConfigProfiles(request);
            default:
                ArrayNode array = this.mapper.createArrayNode();
                JsonNode node = this.doGet(type, null, data, request);
                if (node.isArray()) {
                    array.addAll((ArrayNode) node);
                } else {
                    array.add(node);
                }
                return array;
        }
    }

    @Override
    // Use @CheckForNull to override non-null requirement of superclass
    public JsonNode doPost(String type, @CheckForNull String name,
            JsonNode data, JsonRequest request) throws JsonException {
        // do not log the data: it can contain a session token or a password
        log.debug("doPost(type='{}', name='{}')", type, name);
        // This will be expanded with more cases and warrants a CASE rather than an IF
        switch (type) {
            case JSON.RAILROAD:
                InstanceManager.getDefault(WebServerPreferences.class).setRailroadName(name);
                break;
            case JSON.SESSION_LOGIN:
                return this.postSessionLogin(name, data, request);
            case JSON.SESSION_LOGOUT:
                return this.postSessionLogout(name, data, request);
            case JSON.SESSION_CHANGE_PASSWORD:
                return this.postSessionChangePassword(data, request);
            case JSON.SYSTEM_CONNECTION:
            case JSON.SYSTEM_CONNECTIONS:
                if (this.isSystemConnectionChange(name, data, request)) {
                    return this.postSystemConnection(name, data, request);
                }
                if (data.has(JSON.TOKEN)) {
                    // a client that sends a token means a change: refuse a misspelled field
                    this.checkFields(data, request);
                }
                break;
            case JSON.RESTART:
                return this.postRestart(data, request);
            default:
                log.debug("Received unexpected POST command: '{}'", type);
                break;
        }
        // Implicitly answer all doPost the way an equivalent doGet would be answered.
        return this.doGet(type, name, data, request);
    }

    /**
     * {@inheritDoc}
     * <p>
     * Creates a {@value JSON#SYSTEM_CONNECTION}.
     */
    @Override
    public JsonNode doPut(String type, String name, JsonNode data, JsonRequest request) throws JsonException {
        switch (type) {
            case JSON.SYSTEM_CONNECTION:
            case JSON.SYSTEM_CONNECTIONS:
                return this.putSystemConnection(name, data, request);
            default:
                return super.doPut(type, name, data, request);
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Removes a {@value JSON#SYSTEM_CONNECTION}.
     */
    @Override
    public void doDelete(String type, String name, JsonNode data, JsonRequest request) throws JsonException {
        switch (type) {
            case JSON.SYSTEM_CONNECTION:
            case JSON.SYSTEM_CONNECTIONS:
                this.deleteSystemConnection(name, data, request);
                break;
            default:
                super.doDelete(type, name, data, request);
        }
    }

    /**
     * @return JSON map of complete versions and URL part for protocols
     * @throws JsonException if a protocol version is not available
     */
    public JsonNode getVersion() throws JsonException {
        ObjectNode data = mapper.createObjectNode();
        for (String version : JSON.VERSIONS) {
            try {
                Field field;
                field = JSON.class.getDeclaredField(version.toUpperCase() + "_PROTOCOL_VERSION");
                data.put(field.get(null).toString(), version);
            } catch (
                    IllegalAccessException |
                    IllegalArgumentException |
                    NoSuchFieldException |
                    SecurityException ex) {
                throw new JsonException(500, ex, 0);
            }
        }
        return message(JSON.VERSION, data, 0);
    }

    /**
     * Send a JSON {@link jmri.server.json.JSON#HELLO} message.
     *
     * @param heartbeat seconds in which a client must send a message before its
     *                  connection is broken
     * @param request   the JSON request
     * @return the JSON hello message
     */
    public JsonNode getHello(int heartbeat, @Nonnull JsonRequest request) {
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.JMRI, jmri.Version.name());
        data.put(JSON.JSON, JSON.V5_PROTOCOL_VERSION);
        data.put(JSON.VERSION, JSON.V5);
        data.put(JSON.HEARTBEAT, Math.round(heartbeat * 0.9f));
        data.put(JSON.RAILROAD, InstanceManager.getDefault(WebServerPreferences.class).getRailroadName());
        data.put(JSON.NODE, NodeIdentity.networkIdentity());
        Profile activeProfile = ProfileManager.getDefault().getActiveProfile();
        data.put(JSON.ACTIVE_PROFILE, activeProfile != null ? activeProfile.getName() : null);
        return message(JSON.HELLO, data, request.id);
    }

    /**
     * Get a JSON message with a metadata element from {@link jmri.Metadata}.
     *
     * @param name    The metadata element to get
     * @param request the JSON request
     * @return JSON metadata element
     * @throws JsonException if name is not a recognized metadata element
     */
    public JsonNode getMetadata(@Nonnull String name, @Nonnull JsonRequest request) throws JsonException {
        String metadata = Metadata.getBySystemName(name);
        ObjectNode data = mapper.createObjectNode();
        if (metadata != null) {
            data.put(JSON.NAME, name);
            data.put(JSON.VALUE, Metadata.getBySystemName(name));
        } else {
            throw new JsonException(404,
                    Bundle.getMessage(request.locale, JsonException.ERROR_OBJECT, JSON.METADATA, name),
                    request.id);
        }
        return message(JSON.METADATA, data, request.id);
    }

    /**
     * Get a JSON message with a metadata element from {@link jmri.Metadata}.
     *
     * @param locale The client's Locale.
     * @param name   The metadata element to get.
     * @param id     message id set by client
     * @return JSON metadata element.
     * @throws JsonException if name is not a recognized metadata element.
     */
    public JsonNode getMetadata(Locale locale, String name, int id) throws JsonException {
        return getMetadata(name, new JsonRequest(locale, JSON.V5, JSON.GET, id));
    }

    /**
     * Get a JSON array of metadata elements as listed by
     * {@link jmri.Metadata#getSystemNameList()}.
     *
     * @param request the JSON request
     * @return Array of JSON metadata elements
     * @throws JsonException if thrown by
     *                       {@link #getMetadata(java.util.Locale, java.lang.String, int)}
     */
    public ArrayNode getMetadata(@Nonnull JsonRequest request) throws JsonException {
        ArrayNode root = mapper.createArrayNode();
        for (String name : Metadata.getSystemNameList()) {
            root.add(getMetadata(name, request));
        }
        return root;
    }

    /**
     * Get a running {@link jmri.util.zeroconf.ZeroConfService} using the
     * protocol as the name of the service.
     *
     * @param name    the service protocol
     * @param request the JSON request
     * @return the JSON networkService message
     * @throws JsonException if type is not a running zeroconf networking
     *                       protocol
     */
    public JsonNode getNetworkService(@Nonnull String name, @Nonnull JsonRequest request) throws JsonException {
        for (ZeroConfService service : InstanceManager.getDefault(ZeroConfServiceManager.class).allServices()) {
            if (service.getType().equals(name)) {
                return this.getNetworkService(service, request.id);
            }
        }
        throw new JsonException(404,
                Bundle.getMessage(request.locale, JsonException.ERROR_OBJECT, JSON.NETWORK_SERVICE, name),
                request.id);
    }

    private JsonNode getNetworkService(ZeroConfService service, int id) {
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.NAME, service.getType());
        data.put(JSON.USERNAME, service.getName());
        data.put(JSON.PORT, service.getServiceInfo().getPort());
        data.put(JSON.TYPE, service.getType());
        Enumeration<String> pe = service.getServiceInfo().getPropertyNames();
        while (pe.hasMoreElements()) {
            String pn = pe.nextElement();
            data.put(pn, service.getServiceInfo().getPropertyString(pn));
        }
        return message(JSON.NETWORK_SERVICE, data, id);
    }

    /**
     * @param request the JSON request
     * @return the JSON networkServices message.
     */
    public ArrayNode getNetworkServices(@Nonnull JsonRequest request) {
        ArrayNode root = mapper.createArrayNode();
        InstanceManager.getDefault(ZeroConfServiceManager.class).allServices().stream()
                .forEach(service -> root.add(this.getNetworkService(service, request.id)));
        return root;
    }

    /**
     * @param locale the client's Locale.
     * @param id     message id set by client
     * @return the JSON networkServices message.
     */
    public ArrayNode getNetworkServices(Locale locale, int id) {
        return getNetworkServices(new JsonRequest(locale, JSON.V5, JSON.GET, id));
    }

    /**
     * Send a JSON {@link jmri.server.json.JSON#NODE} message containing the
     * JMRI node identity and former identities.
     *
     * @param request the JSON request
     * @return the JSON node message
     * @see jmri.util.node.NodeIdentity
     */
    public JsonNode getNode(JsonRequest request) {
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.NODE, NodeIdentity.networkIdentity());
        ArrayNode nodes = mapper.createArrayNode();
        NodeIdentity.formerIdentities().stream().forEach(nodes::add);
        data.set(JSON.FORMER_NODES, nodes);
        return message(JSON.NODE, data, request.id);
    }

    /**
     * return a JSON {@link jmri.server.json.JSON#NODE} message containing the
     * requested panel details
     *
     * @param locale the client's Locale
     * @param name   panel name to return
     * @param id     message id set by client
     * @return the JSON panel message.
     * @throws JsonException if panel not found
     */
    public JsonNode getPanel(Locale locale, String name, int id) throws JsonException {
        ArrayNode panels = getPanels(JSON.XML, id);
        for (JsonNode panel : panels) {
            if (panel.path(JSON.DATA).path(JSON.NAME).asText().equals(name)) {
                return message(JSON.PANEL, panel.path(JSON.DATA), id);
            }
        }
        throw new JsonException(404, Bundle.getMessage(locale, JsonException.ERROR_OBJECT, JSON.PANEL, name), id);
    }

    public ObjectNode getPanel(Editor editor, String format, int id) {
        if (editor.getAllowInFrameServlet()) {
            JFrame frame = editor.getTargetFrame();
            if (frame != null) {
                String title = frame.getTitle();
                if (!title.isEmpty() &&
                        !Arrays.asList(InstanceManager.getDefault(WebServerPreferences.class).getDisallowedFrames())
                                .contains(title)) {
                    String type = PANEL_PANEL;
                    String name = "Panel";
                    if (editor instanceof ControlPanelEditor) {
                        type = CONTROL_PANEL;
                        name = "ControlPanel";
                    } else if (editor instanceof LayoutEditor) {
                        type = LAYOUT_PANEL;
                        name = "Layout";
                    } else if (editor instanceof SwitchboardEditor) {
                        type = SWITCHBOARD_PANEL;
                        name = "Switchboard";
                    }
                    ObjectNode data = this.mapper.createObjectNode();
                    data.put(NAME, name + "/" + title.replace(" ", "%20").replace("#", "%23")); // NOI18N
                    data.put(URL, "/panel/" + data.path(NAME).asText() + "?format=" + format); // NOI18N
                    data.put(USERNAME, title);
                    data.put(TYPE, type);
                    return message(PANEL, data, id);
                }
            }
        }
        return null;
    }

    public ArrayNode getPanels(String format, int id) {
        ArrayNode root = mapper.createArrayNode();
        // list loaded Panels (ControlPanelEditor, PanelEditor, LayoutEditor,
        // SwitchboardEditor)
        InstanceManager.getDefault(EditorManager.class).getAll().stream()
                .map(editor -> this.getPanel(editor, format, id))
                .filter(Objects::nonNull).forEach(root::add);
        return root;
    }

    public ArrayNode getPanels(int id) {
        return this.getPanels(JSON.XML, id);
    }

    /**
     * return a JSON {@link jmri.server.json.JSON#NODE} message containing the
     * Railroad from the Railroad Name preferences.
     *
     * @param request the JSON request
     * @return the JSON railroad name message
     */
    public JsonNode getRailroad(@Nonnull JsonRequest request) {
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.NAME, InstanceManager.getDefault(WebServerPreferences.class).getRailroadName());
        return message(JSON.RAILROAD, data, request.id);
    }

    /**
     * return a JSON {@link jmri.server.json.JSON#NODE} message containing the
     * requested systemConnection details
     *
     * @param name    system connection name to return
     * @param request the JSON request
     * @return the JSON systemConnections message
     * @throws JsonException if systemConnection not found
     */
    public JsonNode getSystemConnection(String name, JsonRequest request) throws JsonException {
        for (JsonNode connection : getSystemConnections(request)) {
            JsonNode data = connection.path(JSON.DATA);
            if (data.path(JSON.NAME).asText().equals(name)) {
                return message(JSON.SYSTEM_CONNECTION, data, request.id);
            }
        }
        throw new JsonException(HttpServletResponse.SC_NOT_FOUND,
                Bundle.getMessage(request.locale, JsonException.ERROR_NOT_FOUND, JSON.SYSTEM_CONNECTION, name),
                request.id);
    }

    /**
     * return a JSON array containing the defined system connections
     *
     * @param request the JSON request
     * @return the JSON systemConnections message.
     */
    public ArrayNode getSystemConnections(@Nonnull JsonRequest request) {
        ArrayNode root = mapper.createArrayNode();
        ArrayList<String> prefixes = new ArrayList<>();
        // the GUI thread changes the connections, thus read them there
        List<ObjectNode> configured = ThreadingUtil.runOnGUIwithReturn(() -> {
            List<ObjectNode> list = new ArrayList<>();
            for (ConnectionConfig config : InstanceManager.getDefault(ConnectionConfigManager.class)) {
                if (config.getAdapter() != null && !config.getDisabled()) {
                    list.add(getSystemConnectionData(config, request));
                }
            }
            return list;
        });
        // runOnGUIwithReturn logs an exception of the action and returns null
        for (ObjectNode data : configured != null ? configured : new ArrayList<ObjectNode>()) {
            prefixes.add(data.path(JSON.PREFIX).asText());
            root.add(message(JSON.SYSTEM_CONNECTION, data, request.id));
        }
        InstanceManager.getList(SystemConnectionMemo.class).stream().map(instance -> instance)
                .filter(memo -> (!memo.getDisabled() && !prefixes.contains(memo.getSystemPrefix())))
                .forEach(memo -> {
                    ObjectNode data = mapper.createObjectNode();
                    data.put(JSON.NAME, memo.getUserName());
                    data.put(JSON.PREFIX, memo.getSystemPrefix());
                    data.putNull(JSON.MFG);
                    data.putNull(JSON.DESCRIPTION);
                    prefixes.add(memo.getSystemPrefix());
                    root.add(message(JSON.SYSTEM_CONNECTION, data, request.id));
                });
        // Following is required because despite there being a
        // SystemConnectionMemo for the default internal connection, it is not
        // used for the default internal connection. This allows a client to map
        // the server's internal objects.
        SystemConnectionMemo internal = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        if (!prefixes.contains(internal.getSystemPrefix())) {
            ObjectNode data = mapper.createObjectNode();
            data.put(JSON.NAME, internal.getUserName());
            data.put(JSON.PREFIX, internal.getSystemPrefix());
            data.putNull(JSON.MFG);
            data.putNull(JSON.DESCRIPTION);
            root.add(message(JSON.SYSTEM_CONNECTION, data, request.id));
        }
        return root;
    }

    /**
     * Get a system connection. If the request has the token of a session with
     * the permission to configure connections, the message of a configured
     * connection also has its parameters with their current values, and a
     * disabled connection is also found.
     *
     * @param name    system connection name to return
     * @param data    the request data, with the optional session token
     * @param request the JSON request
     * @return the JSON systemConnection message
     * @throws JsonException if the systemConnection is not found
     */
    private JsonNode getSystemConnection(@Nonnull String name, @Nonnull JsonNode data, @Nonnull JsonRequest request)
            throws JsonException {
        if (hasRemoteConfigurationPermission(data)) {
            ConnectionConfig config = configurator().getConnection(name);
            // with the permission, a disabled connection can be read, as it can be changed
            if (config != null) {
                try {
                    return getChangedSystemConnection(config, request, false);
                } catch (RuntimeException ex) {
                    throw serverError(ex, request);
                }
            }
        }
        return getSystemConnection(name, request);
    }

    /**
     * Get the data for a configured system connection.
     *
     * @param config  the connection
     * @param request the JSON request
     * @return the data
     */
    private ObjectNode getSystemConnectionData(@Nonnull ConnectionConfig config, @Nonnull JsonRequest request) {
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.NAME, config.getConnectionName());
        data.put(JSON.PREFIX, config.getAdapter().getSystemConnectionMemo().getSystemPrefix());
        data.put(JSON.MFG, config.getManufacturer());
        data.put(JSON.DESCRIPTION,
                Bundle.getMessage(request.locale, "ConnectionSucceeded", config.getConnectionName(),
                        config.name(), config.getInfo()));
        data.put(JSON.CONNECTION_TYPE, config.getClass().getName());
        return data;
    }

    private static ConnectionConfigurator configurator() {
        return InstanceManager.getDefault(ConnectionConfigurator.class);
    }

    private ArrayNode getParameters(@Nonnull List<ConnectionConfigurator.Parameter> parameters) {
        ArrayNode array = mapper.createArrayNode();
        for (ConnectionConfigurator.Parameter parameter : parameters) {
            ObjectNode node = array.addObject();
            node.put(JSON.NAME, parameter.getName());
            node.put(JSON.LABEL, parameter.getDisplayName());
            node.put(JSON.TYPE, parameter.getType().name().toLowerCase(Locale.ROOT));
            ArrayNode choices = node.putArray(JSON.CHOICES);
            parameter.getChoices().forEach(choices::add);
            node.put(JSON.VALUE, parameter.getValue());
            node.put(JSON.ADVANCED, parameter.isAdvanced());
        }
        return array;
    }

    private ObjectNode getConnectionTypeData(@Nonnull ConnectionConfigurator.ConnectionType type,
            boolean withName) {
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.NAME, type.getClassName());
        data.put(JSON.MFG, type.getManufacturer());
        if (withName) {
            data.put(JSON.USERNAME, configurator().getName(type));
        }
        return data;
    }

    /**
     * Get the connection types that can be configured, without their
     * parameters.
     * <p>
     * The name of a type is only known to an object of the type. Thus the
     * names are only in the list for one manufacturer, as the preferences
     * window only creates the types of the selected manufacturer. Because
     * this list creates objects, it needs the permission to configure
     * connections.
     *
     * @param data    the request data, with the optional manufacturer and the
     *                session token
     * @param request the JSON request
     * @return the JSON connectionType messages
     * @throws JsonException if a manufacturer is given and the client does not
     *                       have the permission
     */
    public ArrayNode getConnectionTypes(@Nonnull JsonNode data, @Nonnull JsonRequest request) throws JsonException {
        String manufacturer = data.path(JSON.MFG).asText(null);
        if (manufacturer != null) {
            checkRemoteConfigurationPermission(data, request);
        }
        ArrayNode array = mapper.createArrayNode();
        configurator().getConnectionTypes().stream()
                .filter(type -> manufacturer == null || type.getManufacturer().equals(manufacturer))
                .forEach(type -> array.add(message(JSON.CONNECTION_TYPE,
                        getConnectionTypeData(type, manufacturer != null), request.id)));
        return array;
    }

    /**
     * Get a connection type with its parameters and their default values. The
     * parameters come from a new port adapter, thus this request needs the
     * same permission as a change.
     *
     * @param name    the class name of the connection type
     * @param data    the request data with the session token
     * @param request the JSON request
     * @return the JSON connectionType message
     * @throws JsonException if the connection type is not known or the client
     *                       does not have the permission
     */
    public JsonNode getConnectionType(@Nonnull String name, @Nonnull JsonNode data, @Nonnull JsonRequest request)
            throws JsonException {
        checkRemoteConfigurationPermission(data, request);
        ConnectionConfigurator.ConnectionType type = configurator().getConnectionType(name,
                data.path(JSON.MFG).asText(null));
        if (type == null) {
            throw new JsonException(HttpServletResponse.SC_NOT_FOUND,
                    Bundle.getMessage(request.locale, JsonException.ERROR_NOT_FOUND, JSON.CONNECTION_TYPE, name),
                    request.id);
        }
        ObjectNode result = getConnectionTypeData(type, true);
        try {
            result.set(JSON.PARAMETERS, getParameters(configurator().getParameters(type)));
        } catch (ConnectionConfigurator.InvalidValueException ex) {
            throw new JsonException(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, ex.getMessage(request.locale),
                    request.id);
        } catch (RuntimeException ex) {
            throw serverError(ex, request);
        }
        return message(JSON.CONNECTION_TYPE, result, request.id);
    }

    /**
     * Get if a restart of JMRI is necessary to apply connection changes.
     *
     * @param request the JSON request
     * @return the JSON restart message
     */
    public JsonNode getRestart(@Nonnull JsonRequest request) {
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.RESTART_REQUIRED, configurator().isRestartRequired());
        return message(JSON.RESTART, data, request.id);
    }

    /**
     * Restart JMRI one second after the response, so that the client gets the
     * response first. The {@link ShutDownManager} runs the shutdown tasks, and
     * then stops JMRI with exit status 100. The JMRI launch scripts start
     * JMRI again when they get this status.
     *
     * @param data    the request data with the session token
     * @param request the JSON request
     * @return the JSON restart message
     * @throws JsonException if the client does not have the permission
     */
    private JsonNode postRestart(@Nonnull JsonNode data, @Nonnull JsonRequest request) throws JsonException {
        checkPermission(PermissionsSystemAdmin.PERMISSION_REMOTE_RESTART, "ErrorRemoteRestartNotPermitted", data,
                request);
        log.info("Restart requested by a JSON client");
        // two requests close together restart JMRI once
        if (!InstanceManager.getDefault(ShutDownManager.class).isShuttingDown()
                && RESTART_SCHEDULED.compareAndSet(false, true)) {
            TimerUtil.schedule(new TimerTask() {
                @Override
                public void run() {
                    try {
                        InstanceManager.getDefault(ShutDownManager.class).restart();
                    } finally {
                        RESTART_SCHEDULED.set(false);
                    }
                }
            }, 1000);
        }
        return getRestart(request);
    }

    /**
     * The fields of a put or post on a system connection. The service ignores
     * the read-only fields {@value JSON#DESCRIPTION}, {@value JSON#PARAMETERS}
     * and {@value JSON#RESTART_REQUIRED}, so a client can send back the data
     * of a get.
     */
    private static final Set<String> SYSTEM_CONNECTION_FIELDS = Set.of(JSON.NAME, JSON.USERNAME, JSON.PREFIX,
            JSON.MFG, JSON.CONNECTION_TYPE, JSON.VALUES, JSON.TOKEN,
            JSON.DESCRIPTION, JSON.PARAMETERS, JSON.RESTART_REQUIRED);

    /**
     * Check if a post on a system connection changes it. A null field and a
     * field with the current value are not changes, so a client can send back
     * the data of a get without a save and without a restart.
     *
     * @param name    the connection name
     * @param data    the request data
     * @param request the JSON request
     * @return true if the post changes the connection
     */
    private boolean isSystemConnectionChange(@CheckForNull String name, @Nonnull JsonNode data,
            @Nonnull JsonRequest request) {
        JsonNode values = data.path(JSON.VALUES);
        if (!values.isMissingNode() && !values.isNull() && !(values.isObject() && values.isEmpty())) {
            return true;
        }
        JsonNode userName = data.path(JSON.USERNAME);
        if (!userName.isMissingNode() && !userName.isNull() && !userName.asText().equals(name)) {
            return true;
        }
        JsonNode prefix = data.path(JSON.PREFIX);
        if (prefix.isMissingNode() || prefix.isNull()) {
            return false;
        }
        if (name == null) {
            return true;
        }
        try {
            String current = getSystemConnection(name, data, request).path(JSON.DATA).path(JSON.PREFIX).asText(null);
            return !prefix.isTextual() || !prefix.asText().equals(current);
        } catch (JsonException ex) {
            // the change gives the error for a connection that does not exist
            return true;
        }
    }

    /**
     * Create a system connection and save it to the active profile.
     *
     * @param name    the connection name or an empty string for the default
     *                name
     * @param data    the request data
     * @param request the JSON request
     * @return the JSON systemConnection message
     * @throws JsonException if the client does not have the permission or the
     *                       data is not valid
     */
    private JsonNode putSystemConnection(@CheckForNull String name, @Nonnull JsonNode data,
            @Nonnull JsonRequest request) throws JsonException {
        checkRemoteConfigurationPermission(data, request);
        checkFields(data, request);
        String manufacturer = requiredText(data, JSON.MFG, request);
        String className = requiredText(data, JSON.CONNECTION_TYPE, request);
        ConnectionConfigurator.ConnectionType type = configurator().getConnectionType(className, manufacturer);
        if (type == null) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, JsonException.ERROR_NOT_FOUND, JSON.CONNECTION_TYPE, className),
                    request.id);
        }
        // a JSON null name arrives as the text "null", and means no name
        boolean noName = name == null || name.isEmpty() || data.path(JSON.NAME).isNull();
        String userName = noName ? optionalText(data, JSON.USERNAME, request) : name;
        try {
            ConnectionConfig config = configurator().create(type, userName,
                    optionalText(data, JSON.PREFIX, request), values(data, request));
            return getChangedSystemConnection(config, request, true);
        } catch (ConnectionConfigurator.InvalidValueException ex) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST, ex.getMessage(request.locale), request.id);
        } catch (RuntimeException ex) {
            throw serverError(ex, request);
        }
    }

    /**
     * Change a system connection and save it to the active profile.
     *
     * @param name    the connection name
     * @param data    the request data
     * @param request the JSON request
     * @return the JSON systemConnection message
     * @throws JsonException if the client does not have the permission, the
     *                       connection is not found or the data is not valid
     */
    private JsonNode postSystemConnection(@CheckForNull String name, @Nonnull JsonNode data,
            @Nonnull JsonRequest request) throws JsonException {
        checkRemoteConfigurationPermission(data, request);
        checkFields(data, request);
        ConnectionConfig config = getConnectionConfig(name, request);
        String className = optionalText(data, JSON.CONNECTION_TYPE, request);
        String manufacturer = optionalText(data, JSON.MFG, request);
        // another client can remove the connection, which clears its adapter
        String currentManufacturer = ThreadingUtil.runOnGUIwithReturn(
                () -> config.getAdapter() != null ? config.getManufacturer() : null);
        if (currentManufacturer == null) {
            throw new JsonException(HttpServletResponse.SC_NOT_FOUND,
                    Bundle.getMessage(request.locale, JsonException.ERROR_NOT_FOUND, JSON.SYSTEM_CONNECTION, name),
                    request.id);
        }
        if ((className != null && !className.equals(config.getClass().getName()))
                || (manufacturer != null && !manufacturer.equals(currentManufacturer))) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorConnectionTypeChange"), request.id);
        }
        try {
            configurator().change(config, optionalText(data, JSON.USERNAME, request),
                    optionalText(data, JSON.PREFIX, request), values(data, request));
            return getChangedSystemConnection(config, request, true);
        } catch (ConnectionConfigurator.InvalidValueException ex) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST, ex.getMessage(request.locale), request.id);
        } catch (RuntimeException ex) {
            throw serverError(ex, request);
        }
    }

    /**
     * Remove a system connection and save the connections to the active
     * profile. Nothing is removed if the connection does not exist.
     *
     * @param name    the connection name
     * @param data    the request data
     * @param request the JSON request
     * @return the JSON systemConnection message with method delete, for a
     *         socket client
     * @throws JsonException if the client does not have the permission
     */
    JsonNode deleteSystemConnection(@Nonnull String name, @Nonnull JsonNode data,
            @Nonnull JsonRequest request) throws JsonException {
        checkRemoteConfigurationPermission(data, request);
        ConnectionConfig config = configurator().getConnection(name);
        ObjectNode result;
        // another client can remove the connection, which clears its adapter
        ObjectNode current = config == null ? null : ThreadingUtil.runOnGUIwithReturn(
                () -> config.getAdapter() != null ? getSystemConnectionData(config, request) : null);
        if (current != null) {
            result = current;
            try {
                configurator().remove(config);
            } catch (ConnectionConfigurator.InvalidValueException ex) {
                // another client removed it first, which is not an error for a delete
                log.debug("Connection {} was already removed", name);
            } catch (RuntimeException ex) {
                throw serverError(ex, request);
            }
        } else {
            result = mapper.createObjectNode();
            result.put(JSON.NAME, name);
            result.putNull(JSON.PREFIX);
            result.putNull(JSON.MFG);
            result.putNull(JSON.DESCRIPTION);
        }
        result.put(JSON.RESTART_REQUIRED, configurator().isRestartRequired());
        return message(JSON.SYSTEM_CONNECTION, result, JSON.DELETE, request.id);
    }

    private JsonNode getChangedSystemConnection(@Nonnull ConnectionConfig config, @Nonnull JsonRequest request,
            boolean changed) throws JsonException {
        // another client can remove the connection, which clears its adapter,
        // thus read the data and the parameters in one call on the GUI thread
        AtomicReference<RuntimeException> failure = new AtomicReference<>();
        ObjectNode data = ThreadingUtil.runOnGUIwithReturn(() -> {
            if (config.getAdapter() == null) {
                return null;
            }
            try {
                ObjectNode result = getSystemConnectionData(config, request);
                result.set(JSON.PARAMETERS, getParameters(configurator().getParameters(config)));
                return result;
            } catch (RuntimeException ex) {
                failure.set(ex);
                return null;
            }
        });
        if (failure.get() != null) {
            throw serverError(failure.get(), request);
        }
        if (data == null) {
            throw new JsonException(HttpServletResponse.SC_NOT_FOUND,
                    Bundle.getMessage(request.locale, JsonException.ERROR_NOT_FOUND, JSON.SYSTEM_CONNECTION,
                            config.getConnectionName()),
                    request.id);
        }
        if (changed) {
            data.put(JSON.RESTART_REQUIRED, true);
        }
        return message(JSON.SYSTEM_CONNECTION, data, request.id);
    }

    private JsonException serverError(@Nonnull RuntimeException ex, @Nonnull JsonRequest request) {
        log.error("Unable to configure a connection", ex);
        return new JsonException(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, ex, request.id);
    }

    /**
     * @param data the request data with the session token
     * @return true if the permission system is enabled and the session of the
     *         token has the permission to configure connections remotely
     */
    private boolean hasRemoteConfigurationPermission(@Nonnull JsonNode data) {
        PermissionManager manager = InstanceManager.getDefault(PermissionManager.class);
        String token = data.path(JSON.TOKEN).asText("");
        return manager.isEnabled() && manager.isRemotelyLoggedIn(token)
                && manager.hasAtLeastRemotePermission(token, PermissionsSystemAdmin.PERMISSION_REMOTE_CONFIGURATION,
                        BooleanPermission.BooleanValue.TRUE);
    }

    private ConnectionConfig getConnectionConfig(@CheckForNull String name, @Nonnull JsonRequest request)
            throws JsonException {
        ConnectionConfig config = name != null ? configurator().getConnection(name) : null;
        if (config == null) {
            throw new JsonException(HttpServletResponse.SC_NOT_FOUND,
                    Bundle.getMessage(request.locale, JsonException.ERROR_NOT_FOUND, JSON.SYSTEM_CONNECTION, name),
                    request.id);
        }
        return config;
    }

    /**
     * Check that the client may configure connections.
     *
     * @param data    the request data with the session token
     * @param request the JSON request
     * @throws JsonException if the client does not have the permission
     * @see #checkPermission(Permission, String, JsonNode, JsonRequest)
     */
    private void checkRemoteConfigurationPermission(@Nonnull JsonNode data, @Nonnull JsonRequest request)
            throws JsonException {
        checkPermission(PermissionsSystemAdmin.PERMISSION_REMOTE_CONFIGURATION, "ErrorRemoteConfigurationNotPermitted",
                data, request);
    }

    /**
     * Check that the client has a permission. The permission system must be
     * enabled, the client must send the token of a session from
     * {@value JSON#SESSION_LOGIN}, and the user of the session must have the
     * permission.
     *
     * @param permission      the permission
     * @param notPermittedKey the bundle key of the error if the user does not
     *                        have the permission
     * @param data            the request data with the session token
     * @param request         the JSON request
     * @throws JsonException if the client does not have the permission
     */
    private void checkPermission(@Nonnull Permission permission, @Nonnull String notPermittedKey,
            @Nonnull JsonNode data, @Nonnull JsonRequest request) throws JsonException {
        checkPermission(permission, "ErrorRemoteConfigurationDisabled", "ErrorRemoteConfigurationNotLoggedIn",
                notPermittedKey, data, request);
    }

    /**
     * Check that the client has a permission. The permission system must be
     * enabled, the client must send the token of a session from
     * {@value JSON#SESSION_LOGIN}, and the user of the session must have the
     * permission.
     *
     * @param permission      the permission
     * @param disabledKey     the bundle key of the error if the permission
     *                        system is disabled
     * @param notLoggedInKey  the bundle key of the error if the token is not
     *                        of a logged in session
     * @param notPermittedKey the bundle key of the error if the user does not
     *                        have the permission
     * @param data            the request data with the session token
     * @param request         the JSON request
     * @throws JsonException if the client does not have the permission
     */
    private void checkPermission(@Nonnull Permission permission, @Nonnull String disabledKey,
            @Nonnull String notLoggedInKey, @Nonnull String notPermittedKey, @Nonnull JsonNode data,
            @Nonnull JsonRequest request) throws JsonException {
        PermissionManager manager = InstanceManager.getDefault(PermissionManager.class);
        if (!manager.isEnabled()) {
            throw new JsonException(HttpServletResponse.SC_FORBIDDEN,
                    Bundle.getMessage(request.locale, disabledKey), request.id);
        }
        String token = data.path(JSON.TOKEN).asText("");
        if (!manager.isRemotelyLoggedIn(token)) {
            throw new JsonException(HttpServletResponse.SC_UNAUTHORIZED,
                    Bundle.getMessage(request.locale, notLoggedInKey), request.id);
        }
        if (!manager.hasAtLeastRemotePermission(token, permission, BooleanPermission.BooleanValue.TRUE)) {
            throw new JsonException(HttpServletResponse.SC_FORBIDDEN,
                    Bundle.getMessage(request.locale, notPermittedKey), request.id);
        }
    }

    private void checkFields(@Nonnull JsonNode data, @Nonnull JsonRequest request) throws JsonException {
        Iterator<String> fields = data.fieldNames();
        while (fields.hasNext()) {
            String field = fields.next();
            if (!SYSTEM_CONNECTION_FIELDS.contains(field)) {
                throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                        Bundle.getMessage(request.locale, "ErrorUnknownField", field), request.id);
            }
        }
    }

    private String requiredText(@Nonnull JsonNode data, @Nonnull String field, @Nonnull JsonRequest request)
            throws JsonException {
        String value = optionalText(data, field, request);
        if (value == null || value.isEmpty()) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorMissingParameter", field), request.id);
        }
        return value;
    }

    @CheckForNull
    private String optionalText(@Nonnull JsonNode data, @Nonnull String field, @Nonnull JsonRequest request)
            throws JsonException {
        JsonNode node = data.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorNotText", field), request.id);
        }
        return node.asText();
    }

    /**
     * Get the values to set. Each value is a string, an integer or a boolean.
     */
    private Map<String, String> values(@Nonnull JsonNode data, @Nonnull JsonRequest request) throws JsonException {
        Map<String, String> values = new HashMap<>();
        JsonNode node = data.path(JSON.VALUES);
        if (node.isMissingNode() || node.isNull()) {
            return values;
        }
        if (!node.isObject()) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorNotObject", JSON.VALUES), request.id);
        }
        for (Map.Entry<String, JsonNode> field : node.properties()) {
            JsonNode value = field.getValue();
            if (!value.isTextual() && !value.isIntegralNumber() && !value.isBoolean()) {
                throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                        Bundle.getMessage(request.locale, "ErrorNotValue", field.getKey()), request.id);
            }
            values.put(field.getKey(), value.asText());
        }
        return values;
    }

    /**
     * Get a JSON message containing the requested configuration profile.
     *
     * @param profile the requested profile
     * @param manager the in use profile manager
     * @param request the JSON request
     * @return the data for this profile as a JSON Node
     */
    private JsonNode getConfigProfile(@Nonnull Profile profile, @Nonnull ProfileManager manager,
            @Nonnull JsonRequest request) {
        boolean active = profile == manager.getActiveProfile();
        boolean next = profile == manager.getNextActiveProfile();
        boolean isAutoStart = (active && manager.isAutoStartActiveProfile());
        ObjectNode data = mapper.createObjectNode();
        data.put(JSON.USERNAME, profile.getName());
        data.put(JSON.UNIQUE_ID, profile.getUniqueId());
        data.put(JSON.NAME, profile.getId());
        data.put(JSON.IS_ACTIVE_PROFILE, active);
        if (request.version.equals(JSON.V5)) {
            // this is not a property of a profile
            data.put(JSON.IS_AUTO_START, isAutoStart);
        }
        data.put(JSON.IS_NEXT_PROFILE, next);
        return message(JSON.CONFIG_PROFILE, data, request.id);
    }

    /**
     * Get the named configuration profile.
     *
     * @param name    the Profile name
     * @param request the JSON request
     * @return the JSON configProfiles message
     * @throws JsonException if the requested configProfile is not found
     */
    public JsonNode getConfigProfile(@Nonnull String name, @Nonnull JsonRequest request) throws JsonException {
        ProfileManager manager = ProfileManager.getDefault();
        for (Profile profile : manager.getProfiles()) {
            if (profile.getId().equals(name)) {
                return getConfigProfile(profile, manager, request);
            }
        }
        throw new JsonException(HttpServletResponse.SC_NOT_FOUND,
                Bundle.getMessage(request.locale, JsonException.ERROR_OBJECT, JSON.CONFIG_PROFILE, name),
                request.id);
    }

    /**
     * Get a JSON array of all configuration profiles.
     *
     * @param request the JSON request
     * @return the JSON configProfiles message
     */
    public ArrayNode getConfigProfiles(@Nonnull JsonRequest request) {
        ArrayNode root = mapper.createArrayNode();
        ProfileManager manager = ProfileManager.getDefault();
        for (Profile profile : manager.getProfiles()) {
            if (profile != null) {
                root.add(getConfigProfile(profile, manager, request));
            }
        }
        return root;
    }

    /**
     * Handle session login request.
     *
     * @param username the username (may be null if not provided in path)
     * @param data JSON data containing username and password
     * @param request the JSON request
     * @return JSON response with session token or error
     * @throws JsonException if login fails or parameters are missing
     */
    private JsonNode postSessionLogin(@CheckForNull String username, JsonNode data, JsonRequest request) throws JsonException {
        // Extract username and password from JSON data
        String user = username != null ? username : data.path("username").asText("");
        String password = data.path("password").asText("");

        if (user.isEmpty()) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorMissingParameter", "username"), request.id);
        }

        PermissionManager mngr = InstanceManager.getDefault(PermissionManager.class);

        // Check if guest user
        if (mngr.isAGuestUser(user)) {
            throw new JsonException(HttpServletResponse.SC_FORBIDDEN,
                    Bundle.getMessage(request.locale, "ErrorGuestLogin"), request.id);
        }

        // Attempt login
        StringBuilder sessionId = new StringBuilder("");
        boolean result = mngr.remoteLogin(sessionId, request.locale, user, password);

        if (!result) {
            throw new JsonException(HttpServletResponse.SC_UNAUTHORIZED,
                    Bundle.getMessage(request.locale, "ErrorInvalidCredentials"), request.id);
        }

        // Build success response
        ObjectNode root = mapper.createObjectNode();
        root.put(TYPE, JSON.SESSION_LOGIN);
        ObjectNode dataNode = root.putObject(JSON.DATA);
        dataNode.put("authenticationToken", sessionId.toString());

        log.debug("Successful login for user: {}", user);
        return root;
    }

    /**
     * Handle session logout request.
     *
     * @param username the username (may be null)
     * @param data JSON data containing session token or username
     * @param request the JSON request
     * @return JSON response confirming logout
     * @throws JsonException if logout fails
     */
    private JsonNode postSessionLogout(@CheckForNull String username, JsonNode data, JsonRequest request) throws JsonException {
        // Extract token
        String token = data.path("token").asText("");

        if (token.isBlank()) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorMissingParameter", "token"), request.id);
        }

        PermissionManager mngr = InstanceManager.getDefault(PermissionManager.class);
        if (!mngr.isRemotelyLoggedIn(token)) {
            throw new JsonException(HttpServletResponse.SC_NOT_FOUND,
                    Bundle.getMessage(request.locale, "ErrorUnknownSession"), request.id);
        }
        mngr.remoteLogout(token);

        // Build success response
        ObjectNode root = mapper.createObjectNode();
        root.put(TYPE, JSON.SESSION_LOGOUT);
        ObjectNode dataNode = root.putObject(JSON.DATA);
        dataNode.put("authenticationToken", token);

        log.debug("Successful logout for token: {}", token);
        return root;
    }

    /**
     * Handle a request to change the password of the user of a session. The
     * method never returns a password. This method and the permission manager
     * do not log a password. The JSON server can log the whole request at the
     * debug level, with the passwords.
     *
     * @param data    JSON data with the session token, the old password and
     *                the new password
     * @param request the JSON request
     * @return JSON response with an empty data object
     * @throws JsonException if the client is not logged in, does not have the
     *                       permission, the password is not valid, or the
     *                       permission manager cannot save the new password
     */
    private JsonNode postSessionChangePassword(@Nonnull JsonNode data, @Nonnull JsonRequest request)
            throws JsonException {
        checkPermission(PermissionsSystemAdmin.PERMISSION_EDIT_OWN_PASSWORD, "ErrorChangePasswordDisabled",
                "ErrorChangePasswordNotLoggedIn", "ErrorChangePasswordNotPermitted", data, request);
        String oldPassword = optionalText(data, JSON.OLD_PASSWORD, request);
        String newPassword = optionalText(data, JSON.NEW_PASSWORD, request);
        if (oldPassword == null) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorMissingParameter", JSON.OLD_PASSWORD), request.id);
        }
        if (newPassword == null) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorMissingParameter", JSON.NEW_PASSWORD), request.id);
        }
        PermissionManager manager = InstanceManager.getDefault(PermissionManager.class);
        if (newPassword.isBlank() && !manager.isAllowEmptyPasswords()) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorChangePasswordEmpty"), request.id);
        }
        // the same rule as the dialog that changes a password
        if (!newPassword.equals(newPassword.trim())) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorChangePasswordSpaces"), request.id);
        }
        String token = data.path(JSON.TOKEN).asText("");
        boolean changed;
        try {
            changed = manager.remoteChangePassword(token, newPassword, oldPassword);
        } catch (RuntimeException ex) {
            // for example an UncheckedIOException: the permission manager did not change the password
            throw new JsonException(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    Bundle.getMessage(request.locale, "ErrorChangePasswordNotSaved"), request.id);
        }
        if (!changed) {
            // the manager ends a session if the user of the session was removed or replaced
            if (!manager.isRemotelyLoggedIn(token)) {
                throw new JsonException(HttpServletResponse.SC_UNAUTHORIZED,
                        Bundle.getMessage(request.locale, "ErrorChangePasswordNotLoggedIn"), request.id);
            }
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, "ErrorChangePasswordRefused"), request.id);
        }
        return message(JSON.SESSION_CHANGE_PASSWORD, mapper.createObjectNode(), request.id);
    }

    /**
     * Gets the {@link jmri.DccLocoAddress} for a String in the form
     * {@code number(type)} or {@code number}.
     * <p>
     * Type may be {@code L} for long or {@code S} for short. If the type is not
     * specified, type is assumed to be short.
     *
     * @param address the address
     * @return The DccLocoAddress for address
     */
    public static DccLocoAddress addressForString(String address) {
        String[] components = address.split("[()]");
        int number = Integer.parseInt(components[0]);
        boolean isLong = false;
        if (components.length > 1 && "L".equalsIgnoreCase(components[1])) {
            isLong = true;
        }
        return new DccLocoAddress(number, isLong);
    }

    @Override
    public JsonNode doSchema(String type, boolean server, JsonRequest request) throws JsonException {
        int id = request.id;
        switch (type) {
            case JSON.CONFIG_PROFILE:
            case JSON.CONFIG_PROFILES:
                return doSchema(type,
                        server,
                        "jmri/server/json/util/configProfile-server.json",
                        "jmri/server/json/util/configProfile-client.json",
                        id);
            case JSON.NETWORK_SERVICE:
            case JSON.NETWORK_SERVICES:
                return doSchema(type,
                        server,
                        "jmri/server/json/util/networkService-server.json",
                        "jmri/server/json/util/networkService-client.json",
                        id);
            case JSON.PANEL:
            case JSON.PANELS:
                return doSchema(type,
                        server,
                        "jmri/server/json/util/panel-server.json",
                        "jmri/server/json/util/panel-client.json",
                        id);
            case JSON.SYSTEM_CONNECTION:
            case JSON.SYSTEM_CONNECTIONS:
                return doSchema(type,
                        server,
                        "jmri/server/json/util/systemConnection-server.json",
                        "jmri/server/json/util/systemConnection-client.json",
                        id);
            case JSON.CONNECTION_TYPE:
            case JSON.CONNECTION_TYPES:
                return doSchema(type,
                        server,
                        "jmri/server/json/util/connectionType-server.json",
                        "jmri/server/json/util/connectionType-client.json",
                        id);
            case JsonException.ERROR:
            case JSON.LIST:
            case JSON.PONG:
                if (server) {
                    return doSchema(type, server, readSchema(RESOURCE_PATH + type + "-server.json", id), id);
                } else {
                    throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                            Bundle.getMessage(request.locale, "NotAClientType", type), id);
                }
            case JSON.LOCALE:
            case JSON.PING:
                if (!server) {
                    return doSchema(type, server, readSchema(RESOURCE_PATH + type + "-client.json", id), id);
                } else {
                    throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                            Bundle.getMessage(request.locale, "NotAServerType", type), id);
                }
            case JSON.GOODBYE:
            case JSON.HELLO:
            case JSON.METADATA:
            case JSON.NODE:
            case JSON.RAILROAD:
            case JSON.VERSION:
            case JSON.SESSION_LOGIN:
            case JSON.SESSION_LOGOUT:
            case JSON.SESSION_CHANGE_PASSWORD:
            case JSON.RESTART:
                return doSchema(type,
                        server,
                        RESOURCE_PATH + type + "-server.json",
                        RESOURCE_PATH + type + "-client.json",
                        id);
            default:
                throw new JsonException(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                        Bundle.getMessage(request.locale, JsonException.ERROR_UNKNOWN_TYPE, type), id);
        }
    }
}
