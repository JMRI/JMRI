package jmri.server.json.util;

import com.fasterxml.jackson.databind.JsonNode;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.IOException;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.server.json.JSON;
import jmri.server.json.JsonConnection;
import jmri.server.json.JsonException;
import jmri.server.json.JsonRequest;
import jmri.server.json.JsonSocketService;
import jmri.web.server.WebServerPreferences;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 *
 * @author Randall Wood
 */
public class JsonUtilSocketService extends JsonSocketService<JsonUtilHttpService> {

    private PropertyChangeListener rrNameListener;
    private static final Logger log = LoggerFactory.getLogger(JsonUtilSocketService.class);

    public JsonUtilSocketService(JsonConnection connection) {
        super(connection, new JsonUtilHttpService(connection.getObjectMapper()));
    }

    /**
     * Package protected method for unit testing that allows a test HTTP service
     * to be used.
     * 
     * @param connection the connection to use
     * @param service    the supporting HTTP service
     */
    JsonUtilSocketService(JsonConnection connection, JsonUtilHttpService service) {
        super(connection, service);
    }

    @Override
    public void onMessage(String type, JsonNode data, JsonRequest request) throws IOException, JmriException, JsonException {
        String name = data.path(JSON.NAME).asText();
        switch (type) {
            case JSON.LOCALE:
                // do nothing - we only want to prevent an error at this point
                break;
            case JSON.PING:
                this.connection.sendMessage(this.connection.getObjectMapper().createObjectNode().put(JSON.TYPE, JSON.PONG), request.id);
                break;
            case JSON.GOODBYE:
                this.connection.sendMessage(this.connection.getObjectMapper().createObjectNode().put(JSON.TYPE, JSON.GOODBYE), request.id);
                break;
            case JSON.RAILROAD:
                this.onRailroadNameMessage(type, data, request);
                break;
            case JSON.SESSION_LOGIN:
                this.onSessionLoginMessage(type, data, request);
                break;
            case JSON.SESSION_LOGOUT:
                this.onSessionLogoutMessage(type, data, request);
                break;
            case JSON.SESSION_CHANGE_PASSWORD:
                this.onSessionChangePasswordMessage(type, name, data, request);
                break;
            case JSON.SYSTEM_CONNECTION:
            case JSON.SYSTEM_CONNECTIONS:
            case JSON.CONNECTION_TYPE:
            case JSON.CONNECTION_TYPES:
            case JSON.RESTART:
                this.onConfigurationMessage(type, name, data, request);
                break;
            default:
                this.connection.sendMessage(this.service.doPost(type, name, data, request), request.id);
                break;
        }
    }

    /**
     * Process an incoming POST login message
     *
     * Extract username, password
     * Check against authentication backend
     *
     * On success, send a response containing a valid token
     * On Failure, send an exception message
     *
     * @param type Message type
     * @param data JSON payload
     * @param request The original request as received
     * @throws IOException
     * @throws JmriException
     * @throws JsonException
     */
    private void onSessionLoginMessage(String type, JsonNode data, JsonRequest request) throws IOException, JmriException, JsonException {
        String username = data.path("username").asText();
        if (request.method.equals(JSON.POST)) {
            log.debug("Processing login {} from socket service", username);
            this.connection.sendMessage(this.service.doPost(type, username, data, request), request.id);
        }
//        this.connection.sendMessage(this.service.doGet(type, name, data, request), request.id);
    }

    /**
     * Process an incoming POST logout message
     *
     * Extract credential
     * Check against authentication backend
     *
     * On success, invalidate token. Send invalidated token.
     * On Failure, send an exception message.
     *
     * @param type
     * @param data
     * @param request
     * @throws IOException
     * @throws JmriException
     * @throws JsonException
     */
    private void onSessionLogoutMessage(String type, JsonNode data, JsonRequest request) throws IOException, JmriException, JsonException {
        if (request.method.equals(JSON.POST)) {
            // JMRI developers assess the risk of logging the token further down the stack as low
            this.connection.sendMessage(this.service.doPost(type, data.path(JSON.USERNAME).asText(), data, request), request.id);
        }
    }

    /**
     * Process an incoming message to change the password of the user of a
     * session. Only a post changes the password. The service refuses the other
     * methods, so that no other method sends a password.
     *
     * @param type    the message type
     * @param name    the name of the object
     * @param data    the JSON payload
     * @param request the original request
     * @throws IOException   if the message cannot be sent
     * @throws JsonException if the request is not valid or not permitted
     */
    private void onSessionChangePasswordMessage(String type, String name, JsonNode data, JsonRequest request)
            throws IOException, JsonException {
        if (request.method.equals(JSON.POST)) {
            this.connection.sendMessage(this.service.doPost(type, name, data, request), request.id);
        } else if (request.method.equals(JSON.PUT)) {
            this.connection.sendMessage(this.service.doPut(type, name, data, request), request.id);
        } else if (request.method.equals(JSON.DELETE)) {
            this.service.doDelete(type, name, data, request);
        } else {
            this.connection.sendMessage(this.service.doGet(type, null, data, request), request.id);
        }
    }

    /**
     * Process a message about the configuration of connections or a restart.
     * The method of the request selects the action, as for the HTTP methods.
     *
     * @param type    the message type
     * @param name    the name of the object
     * @param data    the JSON payload
     * @param request the original request
     * @throws IOException   if the message cannot be sent
     * @throws JsonException if the request is not valid or not permitted
     */
    private void onConfigurationMessage(String type, String name, JsonNode data, JsonRequest request)
            throws IOException, JsonException {
        switch (request.method) {
            case JSON.PUT:
                this.connection.sendMessage(this.service.doPut(type, name, data, request), request.id);
                break;
            case JSON.POST:
                this.connection.sendMessage(this.service.doPost(type, name, data, request), request.id);
                break;
            case JSON.DELETE:
                if (JSON.SYSTEM_CONNECTION.equals(type) || JSON.SYSTEM_CONNECTIONS.equals(type)) {
                    this.connection.sendMessage(this.service.deleteSystemConnection(name, data, request), request.id);
                } else {
                    this.service.doDelete(type, name, data, request);
                }
                break;
            default:
                this.connection.sendMessage(this.service.doGet(type, name.isEmpty() ? null : name, data, request),
                        request.id);
                break;
        }
    }

    private void onRailroadNameMessage(String type, JsonNode data, JsonRequest request) throws IOException, JmriException, JsonException {
        String name = data.path(JSON.NAME).asText();
        // Follow up handling a POST (change railroad name command) with the same answer as a GET (ask)
        if (request.method.equals(JSON.POST)) {
            log.debug("Processing change railroad name to {} from socket service", name);
            this.connection.sendMessage(this.service.doPost(type, name, data, request), request.id);
        }
        this.connection.sendMessage(this.service.doGet(type, name, data, request), request.id);
        this.rrNameListener = (PropertyChangeEvent evt) -> {
            try {
                this.handleRailroadChange();
            } catch (IOException ex) {
                InstanceManager.getDefault(WebServerPreferences.class).removePropertyChangeListener(this.rrNameListener);
            }
        };
        InstanceManager.getOptionalDefault(WebServerPreferences.class).ifPresent(preferences -> preferences.addPropertyChangeListener(this.rrNameListener));
    }

    @Override
    public void onList(String type, JsonNode data, JsonRequest request) throws IOException, JmriException, JsonException {
        this.connection.sendMessage(this.service.doGetList(type, data, request), request.id);
    }

    @Override
    public void onClose() {
        InstanceManager.getOptionalDefault(WebServerPreferences.class).ifPresent(preferences -> preferences.removePropertyChangeListener(this.rrNameListener));
    }

    private void handleRailroadChange() throws IOException {
        try {
            connection.sendMessage(service.doGet(JSON.RAILROAD, null, connection.getObjectMapper().createObjectNode(), new JsonRequest(this.connection.getLocale(), JSON.V5, JSON.GET, 0)), 0);
        } catch (JsonException ex) {
            this.connection.sendMessage(ex.getJsonMessage(), 0);
        }
    }
}
