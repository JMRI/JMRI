package jmri.jmrit.withrottle;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;

import jmri.InstanceManager;
import jmri.util.zeroconf.ZeroConfService;
import jmri.util.zeroconf.ZeroConfServiceEvent;
import jmri.util.zeroconf.ZeroConfServiceListener;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Copied from UserInterface, but with the UI stuff removed. Sets up to
 * advertise service, and creates a thread for it to run in.
 * <p>
 * listen() has to run in a separate thread.
 *
 * @author Brett Hoffman Copyright (C) 2009, 2010
 * @author Paul Bender Copyright (C) 2018
 */
public class FacelessServer implements DeviceListener, DeviceManager, ZeroConfServiceListener {

    private static final Logger log = LoggerFactory.getLogger(FacelessServer.class);

    int port;
    ZeroConfService service;
    volatile boolean isListen = true;
    ServerSocket socket = null;
    // the thread allowed to listen; a thread left over from before a stop finds it is not this one and ends
    private Thread serverThread = null;
    // guards isListen, socket, service and serverThread between the server thread and stop or start
    private final Object listenLock = new Object();
    private final ArrayList<DeviceServer> deviceList = new ArrayList<>();
    private final ArrayList<DeviceListener> deviceListenerList = new ArrayList<>();
    private int threadNumber = 1;

    FacelessServer() {
        startServerThread();
        setShutDownTask();
    } // End of constructor

    /**
     * Listen for connections until the server is disabled. Runs on the server
     * thread started by the constructor or by {@link #enableServer()}; a call
     * from any other thread returns at once.
     */
    @Override
    public void listen() {
        int socketPort = InstanceManager.getDefault(WiThrottlePreferences.class).getPort();
        ServerSocket listening;

        synchronized (listenLock) {
            if (!isListen || Thread.currentThread() != serverThread) {
                log.debug("WiThrottle server stopped or restarted before this thread could listen");
                return;
            }
            try { //Create socket on available port
                listening = new ServerSocket(socketPort);
            } catch (IOException e1) {
                log.error("New ServerSocket({}) Failed during listen()", socketPort);
                return;
            }
            socket = listening;
            port = listening.getLocalPort();
        }
        log.debug("WiThrottle listening on TCP port: {}", port);

        ZeroConfService published = ZeroConfService.create("_withrottle._tcp.local.", port);
        published.addEventListener(this);
        published.publish();
        synchronized (listenLock) {
            if (socket == listening) {
                service = published;
                published = null;
            }
        }
        if (published != null) { // stopped while publishing
            published.stop();
            return;
        }

        addDeviceListener(this);

        while (true) { //Create DeviceServer threads
            DeviceServer device;
            try {
                log.info("Creating new WiThrottle DeviceServer(socket) on port {}, waiting for incoming connection...", port);
                Socket client = listening.accept();  //blocks here until a connection is made
                device = new DeviceServer(client, this);

                String threadName = "DeviceServer-" + threadNumber++;  // NOI18N
                Thread t = jmri.util.ThreadingUtil.newThread(device, threadName);
                for (DeviceListener dl : deviceListenerList) {
                    device.addDeviceListener(dl);
                }
                boolean stopped;
                synchronized (listenLock) {
                    stopped = (socket != listening);
                    if (!stopped) {
                        // listed now, so that a stop from here on closes it
                        notifyDeviceConnected(device);
                    }
                }
                if (stopped) { // stopped while accepting
                    device.closeThrottles();
                    return;
                }
                log.debug("Starting thread '{}'", threadName);  // NOI18N
                t.start();
            } catch (IOException e3) {
                if (!listening.isClosed()) {
                    log.error("Listen Failed on port {}", port);
                }
                return;
            }

        }

    }

    // package protected getters
    ZeroConfService getZeroConfService() {
        return service;
    }

    int getPort() {
        return port;
    }

    /**
     * Add a device listener that will be added for each new device connection
     *
     * @param dl the device listener to add
     */
    @Override
    public void addDeviceListener(DeviceListener dl) {
        if (!deviceListenerList.contains(dl)) {
            deviceListenerList.add(dl);
        }
    }

    /**
     * Remove a device listener from the list that will be added for each new
     * device connection
     *
     * @param dl the device listener to remove
     */
    @Override
    public void removeDeviceListener(DeviceListener dl) {
        if (deviceListenerList.contains(dl)) {
            deviceListenerList.remove(dl);
        }
    }

    @Override
    public void notifyDeviceConnected(DeviceServer device) {
        if (!deviceList.contains(device)) {
            deviceList.add(device);
        }
    }

    @Override
    public void notifyDeviceDisconnected(DeviceServer device) {
        if (deviceList.size() < 1) {
            return;
        }
        if (!deviceList.remove(device)) {
            return;
        }

        device.removeDeviceListener(this);
    }

//    public void notifyDeviceAddressChanged(DeviceServer device){
//    }
    /**
     * Received an UDID, filter out any duplicate.
     *
     * @param device the device to filter for duplicates
     */
    @Override
    public void notifyDeviceInfoChanged(DeviceServer device) {

        //  Filter duplicate connections
        if ((device.getUDID() != null)) {
            for (DeviceServer listDevice : deviceList) {
                if (device != listDevice && device.getUDID().equals(listDevice.getUDID())) {
                    //  If in here, array contains duplicate of a device
                    log.debug("Has duplicate of device '{}', clearing old one.", listDevice.getUDID());
                    listDevice.closeThrottles();
                    break;
                }
            }
        }
    }

    public ArrayList<DeviceServer> getDeviceList() {
        return deviceList;
    }

    @Override
    public void notifyDeviceAddressChanged(DeviceServer device) {
        // TODO Auto-generated method stub

    }

    private String rosterGroup = null;

    @Override
    public void setSelectedRosterGroup(String group) {
        rosterGroup = group;
    }

    @Override
    public String getSelectedRosterGroup() {
        return rosterGroup;
    }

    @Override
    public void serviceQueued(ZeroConfServiceEvent se) {
    }

    @Override
    public void servicePublished(ZeroConfServiceEvent se) {
        try {
            log.info("Published ZeroConf service for '{}' on {}:{}", se.getService().getKey(), se.getAddress().getHostAddress(), port); // NOI18N
        } catch (NullPointerException ex) {
            log.error("NPE in FacelessServer.servicePublished(): {}", ex.getLocalizedMessage());
        }
    }

    // package protected method to disable the server.
    void disableServer() {
        ZeroConfService published;
        synchronized (listenLock) {
            isListen = false;
            published = service;
            service = null;
            if (socket != null) {
                try {
                    socket.close();
                    log.debug("closed socket in ServerThread");
                } catch (IOException ex) {
                    log.error("socket in ServerThread won't close");
                }
                socket = null;
            }
        }
        stopDevices();
        if (published != null) {
            published.stop();
        }
    }

    /**
     * Start the server again after {@link #disableServer()}, on a new server
     * thread. Does nothing while the server is running.
     */
    void enableServer() {
        Thread t;
        synchronized (listenLock) {
            if (isListen) {
                return;
            }
            isListen = true;
            t = newServerThread();
        }
        t.start();
    }

    private void startServerThread() {
        Thread t;
        synchronized (listenLock) {
            t = newServerThread();
        }
        t.start();
    }

    // call holding listenLock
    private Thread newServerThread() {
        serverThread = new DeviceManagerThread(this);
        return serverThread;
    }

    // Clear out the deviceList array and close each device thread
    private void stopDevices() {
        DeviceServer device;
        int cnt = 0;
        if (deviceList.size() > 0) {
            do {
                device = deviceList.get(0);
                if (device != null) {
                    device.closeThrottles(); //Tell device to stop its throttles,
                    device.closeSocket();   //close its sockets
                    //close() will throw read error and it will be caught
                    //and drop the thread.
                    cnt++;
                    if (cnt > 200) {
                        break;
                    }
                }
            } while (!deviceList.isEmpty());
        }
        deviceList.clear();
    }

    private void setShutDownTask() {
        jmri.InstanceManager.getDefault(jmri.ShutDownManager.class).register(this::disableServer);
    }

    @Override
    public void serviceUnpublished(ZeroConfServiceEvent se) {
    }

}
