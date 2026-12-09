package apps;

import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import jmri.InstanceManager;
import jmri.PermissionManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.web.server.WebServer;
import jmri.web.server.WebServerPreferences;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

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

    /**
     * The argument /enable_permissions turns the permission system on and stores the setting before the
     * application loads the configuration file of the profile. A startup action of the profile can start a server,
     * so the setting must be in effect then.
     */
    @Test
    public void testEnablePermissionsArgumentIsAppliedBeforeConfigurationLoad(@TempDir Path preferencesDirectory)
            throws Exception {
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        PermissionArgumentsTest.setAdminPassword(preferencesDirectory, "not the default password");
        try {
            Assertions.assertTrue(startAndGetEnabledAtConfigurationLoad("/enable_permissions"),
                    "The permission system is on when the application loads the configuration file");
            Assertions.assertTrue(Files.readString(preferencesDirectory.resolve(".permissions.xml"))
                    .contains("<Enabled>yes</Enabled>"), "The setting is stored");
        } finally {
            // all permission managers share the administrator user
            PermissionArgumentsTest.setAdminPassword(preferencesDirectory, "jmri");
        }
    }

    /**
     * The argument /disable_permissions turns the permission system off when it is on and nobody is logged in.
     */
    @Test
    public void testDisablePermissionsArgumentIsAppliedBeforeConfigurationLoad(@TempDir Path preferencesDirectory)
            throws Exception {
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        PermissionArgumentsTest.setAdminPassword(preferencesDirectory, "not the default password");
        try {
            Assertions.assertTrue(startAndGetEnabledAtConfigurationLoad("/enable_permissions"));

            Assertions.assertFalse(startAndGetEnabledAtConfigurationLoad("/disable_permissions"),
                    "The permission system is off when the application loads the configuration file");
            Assertions.assertTrue(Files.readString(preferencesDirectory.resolve(".permissions.xml"))
                    .contains("<Enabled>no</Enabled>"), "The setting is stored");
        } finally {
            PermissionArgumentsTest.setAdminPassword(preferencesDirectory, "jmri");
        }
    }

    /**
     * An application that extends AppsBase and is not JmriFaceless does not accept the permission arguments. It logs
     * a warning for each argument and does not change the permission system or the settings file.
     */
    @Test
    public void testOtherApplicationIgnoresPermissionArguments(@TempDir Path preferencesDirectory) throws Exception {
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        PermissionArgumentsTest.setAdminPassword(preferencesDirectory, "not the default password");
        try {
            for (String argument : new String[]{"/enable_permissions", "/Disable_Permissions"}) {
                AtomicBoolean enabledAtConfigurationLoad = new AtomicBoolean(true);
                new AppsBase("OtherApplication", "OtherConfig3.xml", new String[]{argument}) {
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
                        // Nothing to install for this test
                    }

                    @Override
                    protected void setAndLoadPreferenceFile() {
                        enabledAtConfigurationLoad.set(
                                InstanceManager.getDefault(PermissionManager.class).isEnabled());
                    }
                };
                JUnitAppender.assertWarnMessage("This application does not accept the argument " + argument
                        + ". The permission system does not change."
                        + " Use the Permissions preferences to turn it on or off.");
                Assertions.assertFalse(enabledAtConfigurationLoad.get(), "The permission system does not change");
                Assertions.assertFalse(Files.exists(preferencesDirectory.resolve(".permissions.xml")),
                        "The settings file is not written");
            }
        } finally {
            PermissionArgumentsTest.setAdminPassword(preferencesDirectory, "jmri");
        }
    }

    /**
     * Construct the application with one argument and read the setting of the permission system at the moment
     * when the application loads the configuration file of the profile.
     */
    private static boolean startAndGetEnabledAtConfigurationLoad(String argument) {
        AtomicBoolean enabledAtConfigurationLoad = new AtomicBoolean(false);
        new JmriFaceless(new String[]{argument}) {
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
                // Nothing to install for this test
            }

            @Override
            protected void setAndLoadPreferenceFile() {
                enabledAtConfigurationLoad.set(InstanceManager.getDefault(PermissionManager.class).isEnabled());
            }
        };
        return enabledAtConfigurationLoad.get();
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
