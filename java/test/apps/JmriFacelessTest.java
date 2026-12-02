package apps;

import java.net.ServerSocket;

import jmri.InstanceManager;
import jmri.util.JUnitUtil;
import jmri.web.server.WebServer;
import jmri.web.server.WebServerPreferences;

import org.junit.jupiter.api.*;

/**
 *
 * Tests for the JmriFaceless application.
 *
 * @author Paul Bender Copyright (C) 2016
 */
public class JmriFacelessTest {

    @Test
    public void testCtor() {
        String Args[] = {};
        AppsBase a = new JmriFaceless(Args) {
            // force the application to not actually start.
            // Just checking construction.
            @Override
            public void start() {
            }

            @Override
            protected void configureProfile() {
                JUnitUtil.resetInstanceManager();
            }

            @Override
            protected void installConfigurationManager() {
                JUnitUtil.initConfigureManager();
                JUnitUtil.initDefaultUserMessagePreferences();
            }

            @Override
            protected void installManagers() {
                JUnitUtil.initInternalTurnoutManager();
                JUnitUtil.initInternalLightManager();
                JUnitUtil.initInternalSensorManager();
                JUnitUtil.initRouteManager();
                JUnitUtil.initMemoryManager();
                JUnitUtil.initDebugThrottleManager();
            }
        };
        Assertions.assertNotNull(a);
        // shutdown the application
        AppsBase.handleQuit();
        JUnitUtil.waitFor( () ->
           ((jmri.managers.DefaultShutDownManager)jmri.InstanceManager.getDefault(jmri.ShutDownManager.class)).
            isShutDownComplete(),"Shutdown complete");
    }

    @Test
    public void testStartStartsWebServer() throws Exception {
        String[] args = {};
        JmriFaceless a = new JmriFaceless(args) {
            @Override
            protected void configureProfile() {
                JUnitUtil.resetInstanceManager();
            }

            @Override
            protected void installConfigurationManager() {
                JUnitUtil.initConfigureManager();
                JUnitUtil.initDefaultUserMessagePreferences();
            }

            @Override
            protected void installManagers() {
                JUnitUtil.initZeroConfServiceManager();
            }
        };
        // use a free port, not the port of the preferences
        try (ServerSocket socket = new ServerSocket(0)) {
            InstanceManager.getDefault(WebServerPreferences.class).setPort(socket.getLocalPort());
        }
        WebServer server = WebServer.getDefault();
        try {
            a.start();
            JUnitUtil.waitFor(server::isStarted, "web server started");
            // a second start, as from a startup action of the profile, does not start another server
            a.start();
            server.start();
            Assertions.assertSame(server, WebServer.getDefault());
            Assertions.assertTrue(server.isStarted());
        } finally {
            server.stop();
            JUnitUtil.waitFor(server::isStopped, "web server stopped");
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetApplication();
        JUnitUtil.resetProfileManager();
    }

    @AfterEach
    public void tearDown() {
        // the web server test uses the mock ZeroConf manager; reset it also after a failure
        Assertions.assertTrue(JUnitUtil.resetZeroConfServiceManager());
        JUnitUtil.resetApplication();
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }

}
