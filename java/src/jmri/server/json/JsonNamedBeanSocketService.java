package jmri.server.json;

import static jmri.server.json.JSON.DATA;
import static jmri.server.json.JSON.DELETE;
import static jmri.server.json.JSON.GET;
import static jmri.server.json.JSON.NAME;
import static jmri.server.json.JSON.POST;
import static jmri.server.json.JSON.PUT;

import com.fasterxml.jackson.databind.JsonNode;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import jmri.JmriException;
import jmri.NamedBean;
import jmri.util.ThreadingUtil;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Abstract implementation of JsonSocketService with specific support for
 * {@link jmri.NamedBean} objects. Note that services requiring support for
 * multiple classes of NamedBean cannot extend this class.
 *
 * @author Randall Wood (C) 2019
 * @param <T> the NamedBean class supported by this service
 * @param <H> the supporting JsonNamedBeanHttpService class
 */
public class JsonNamedBeanSocketService<T extends NamedBean, H extends JsonNamedBeanHttpService<T>> extends JsonSocketService<H> {

    protected final HashMap<T, NamedBeanListener> beanListeners = new HashMap<>();
    protected final ManagerListener managerListener = new ManagerListener();
    private static final Logger log = LoggerFactory.getLogger(JsonNamedBeanSocketService.class);

    // whether the client has asked for the list, so is sent it again when it changes
    private boolean listening = false;

    public JsonNamedBeanSocketService(JsonConnection connection, H service) {
        super(connection, service);
    }

    @Override
    public void onMessage(String type, JsonNode data, JsonRequest request)
            throws IOException, JmriException, JsonException {
        String name = data.path(NAME).asText();
        T bean = null;
        // protect against a request made with a user name instead of a system name
        if (!request.method.equals(PUT)) {
            bean = service.getManager().getBySystemName(name);
            if (bean == null) {
                bean = service.getManager().getByUserName(name);
                if (bean != null) {
                    // set to warn so users can provide specific feedback to developers of JSON clients
                    log.warn("{} request for {} made with user name \"{}\"; should use system name", request.method, type, name);
                    name = bean.getSystemName();
                } // service will throw appropriate error to client later if bean is still null
            }
        }
        switch (request.method) {
            case DELETE:
                service.doDelete(type, name, data, request);
                break;
            case POST:
                connection.sendMessage(service.doPost(type, name, data, request), request.id);
                break;
            case PUT:
                JsonNode message = service.doPut(type, name, data, request);
                connection.sendMessage(message, request.id);
                bean = service.getManager().getBySystemName(message.path(DATA).path(NAME).asText());
                break;
            case GET:
            default:
                connection.sendMessage(service.doGet(type, name, data, request), request.id);
        }
        if (!beanListeners.containsKey(bean)) {
            addListenerToBean(bean);
        }
    }

    @Override
    public void onList(String type, JsonNode data, JsonRequest request) throws IOException, JmriException, JsonException {
        connection.sendMessage(service.doGetList(type, data, request), request.id);
        // send the list again when it changes
        synchronized (this) {
            if (!listening) {
                listening = true;
                service.getManager().addPropertyChangeListener(managerListener);
            }
        }
    }

    @Override
    public void onClose() {
        beanListeners.values().stream().forEach(listener -> listener.bean.removePropertyChangeListener(listener));
        beanListeners.clear();
        stopListening();
    }

    private synchronized void stopListening() {
        listening = false;
        service.getManager().removePropertyChangeListener(managerListener);
    }

    private synchronized boolean isListening() {
        return listening;
    }

    protected void addListenerToBean(String name) {
        addListenerToBean(service.getManager().getBySystemName(name));
    }

    protected void addListenerToBean(T bean) {
        if (bean != null) {
            NamedBeanListener listener = new NamedBeanListener(bean);
            bean.addPropertyChangeListener(listener);
            this.beanListeners.put(bean, listener);
        }
    }

    protected void removeListenersFromRemovedBeans() {
        for (T bean : new HashSet<>(beanListeners.keySet())) {
            if (service.getManager().getBySystemName(bean.getSystemName()) == null) {
                beanListeners.remove(bean);
            }
        }
    }

    protected class NamedBeanListener implements PropertyChangeListener {

        public final T bean;

        public NamedBeanListener(T bean) {
            this.bean = bean;
        }

        @Override
        public void propertyChange(PropertyChangeEvent evt) {
            try {
                JsonRequest request = new JsonRequest(getLocale(), getVersion(), JSON.GET, 0);
                // the bean's whole state: a client that is behind needs only the latest
                connection.sendMessage(service.doGet(this.bean, this.bean.getSystemName(), service.getType(), request),
                        request, this);
            } catch (
                    IOException |
                    JsonException ex) {
                // if we get an error, unregister as listener
                this.bean.removePropertyChangeListener(this);
                beanListeners.remove(this.bean);
            }
        }
    }

    /**
     * Sends the list again when the manager's list changes.
     * <p>
     * The list is sent once for all the changes made in one go on the layout
     * thread (Swing thread): adding a bean, for example, changes "beans" then
     * "length", and loading a file adds many beans. A list still waiting to be
     * sent to a client that is behind is replaced by the newer one.
     */
    protected class ManagerListener implements PropertyChangeListener {

        private boolean pending = false;

        @Override
        public void propertyChange(PropertyChangeEvent evt) {
            synchronized (this) {
                if (pending) {
                    return;
                }
                pending = true;
            }
            ThreadingUtil.runOnLayoutEventually(this::sendList);
        }

        private void sendList() {
            synchronized (this) {
                pending = false;
            }
            // a list queued before a send failed or the client closed is not sent
            if (!isListening()) {
                return;
            }
            // a bean may have been removed: forget its listener
            removeListenersFromRemovedBeans();
            try {
                handleChange();
            } catch (IOException ex) {
                // if we get an error, unregister as listener
                log.debug("deregistering {} manager listener due to IOException", service.getType());
                stopListening();
            }
        }

        private void handleChange() throws IOException {
            JsonRequest request = new JsonRequest(getLocale(), getVersion(), JSON.GET, 0);
            try {
                // send the new list
                connection.sendMessage(service.doGetList(service.getType(),
                        service.getObjectMapper().createObjectNode(), request), request, this);
            } catch (JsonException ex) {
                log.warn("json error sending {}: {}", service.getType(), ex.getJsonMessage());
                connection.sendMessage(ex.getJsonMessage(), 0);
            }
        }
    }
}
