package jmri.jmrit.withrottle;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import jmri.InstanceManager;
import jmri.NamedBeanHandleManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Test simple functioning of FacelessServer
 *
 * @author Paul Bender Copyright (C) 2016
 * @author Keith Bruce Copyright (C) 2026
 */
public class FacelessServerTest {

    private FacelessServer server = null;
    private FacelessServer listening = null; // a server that really listens

    @Test
    public void testFacelessServerCtor() {
        Assertions.assertNotNull(server, "exists" );
    }

    @Test
    public void testGetDeviceList() {
        Assertions.assertNotNull(server);
        Assertions.assertNotNull( server.getDeviceList(), "exists" );
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    public void testStartAfterStopServesDevices() throws IOException {
        listening = new FacelessServer();
        waitForListening();

        // a device is connected when the server stops
        try (Socket device = connect()) {
            JUnitUtil.waitFor(() -> JUnitUtil.getThreadByName("DeviceServer-1") != null, "device thread running");
            listening.disableServer();
            Assertions.assertTrue(listening.getDeviceList().isEmpty(), "stop closes the device");
            JUnitUtil.waitThreadTerminated("DeviceServer-1");
            JUnitAppender.assertWarnMessageStartsWith("readLine from device");
        }

        listening.enableServer();
        waitForListening();
        try (Socket device = connect()) {
            quit(device, "DeviceServer-2");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    public void testQuickStopStartLeavesOneListener() throws IOException {
        listening = new FacelessServer();
        waitForListening();

        listening.disableServer();
        listening.enableServer();
        listening.disableServer();
        listening.enableServer();
        waitForListening();

        JUnitUtil.waitFor(() -> serverThreads() == 1, "one server thread left");
        try (Socket device = connect()) {
            quit(device, "DeviceServer-1");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    public void testStartWhileRunningDoesNothing() {
        listening = new FacelessServer();
        waitForListening();
        ServerSocket before = listening.socket;

        listening.enableServer();

        Assertions.assertEquals(1, serverThreads(), "no second server thread");
        Assertions.assertSame(before, listening.socket, "still the same listening socket");
    }

    // the server is listening once its ZeroConf service is published
    private void waitForListening() {
        JUnitUtil.waitFor(() -> listening.getZeroConfService() != null, "server listening");
    }

    // connect and read the greeting, which the server sends only to a device it is serving
    private Socket connect() throws IOException {
        Socket device = new Socket(InetAddress.getLoopbackAddress(), listening.getPort());
        device.setSoTimeout(10000);
        BufferedReader in = new BufferedReader(new InputStreamReader(device.getInputStream(), StandardCharsets.UTF_8));
        String greeting = in.readLine();
        Assertions.assertNotNull(greeting, "server answers");
        Assertions.assertTrue(greeting.startsWith("VN"), "greeting is the version, not " + greeting);
        return device;
    }

    // the server lists the device and runs its thread; the device quits, and that thread ends
    private void quit(Socket device, String threadName) throws IOException {
        JUnitUtil.waitFor(() -> listening.getDeviceList().size() == 1, "device listed");
        JUnitUtil.waitFor(() -> JUnitUtil.getThreadByName(threadName) != null, "device thread running");
        device.getOutputStream().write("Q\n".getBytes(StandardCharsets.UTF_8));
        device.getOutputStream().flush();
        JUnitUtil.waitThreadTerminated(threadName);
        JUnitUtil.waitFor(() -> listening.getDeviceList().isEmpty(), "device no longer listed");
    }

    private static long serverThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.isAlive() && "WiThrottleServer".equals(t.getName()))
                .count();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initTimeProviderManager();
        server = new FacelessServer(){
            @Override
            public void listen(){
            }
        };
        // for the tests with a server that really listens
        JUnitUtil.resetProfileManager();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDebugCommandStation();
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initZeroConfServiceManager();
        InstanceManager.setDefault(NamedBeanHandleManager.class, new NamedBeanHandleManager());
        InstanceManager.getDefault(WiThrottlePreferences.class).setPort(0); // any free port
    }

    @AfterEach
    public void tearDown() {
        Assertions.assertNotNull(server);
        server.disableServer();
        JUnitUtil.waitFor( () -> { return !server.isListen; },"Server stops listening flag");
        if (listening != null) {
            listening.disableServer();
            listening = null;
        }
        JUnitUtil.waitFor(() -> serverThreads() == 0, "server threads ended");

        JUnitUtil.clearShutDownManager();
        Assertions.assertTrue(JUnitUtil.resetZeroConfServiceManager());
        JUnitUtil.tearDown();
    }

}
