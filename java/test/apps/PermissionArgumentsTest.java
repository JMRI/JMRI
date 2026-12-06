package apps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import jmri.InstanceManager;
import jmri.PermissionManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the startup arguments that turn the permission system on or off.
 *
 * @author Alix ANNERAUD Copyright 2026
 */
public class PermissionArgumentsTest {

    private static final String CONFIGURATION_FILENAME_PROPERTY = "org.jmri.Apps.configFilename";
    private static final String DEFAULT_FILENAME = "JmriFacelessConfig3.xml";

    private String savedConfigurationFilename;
    private String savedPreferencesDirectory;

    @TempDir
    Path preferencesDirectory;

    @Test
    public void testIsPermissionArgument() {
        assertTrue(PermissionArguments.isPermissionArgument("/enable_permissions"));
        assertTrue(PermissionArguments.isPermissionArgument("/disable_permissions"));
        assertTrue(PermissionArguments.isPermissionArgument("/Enable_Permissions"));
        assertTrue(PermissionArguments.isPermissionArgument("/DISABLE_PERMISSIONS"));
    }

    @Test
    public void testIsNotPermissionArgument() {
        assertFalse(PermissionArguments.isPermissionArgument(null));
        assertFalse(PermissionArguments.isPermissionArgument(""));
        assertFalse(PermissionArguments.isPermissionArgument("enable_permissions"));
        assertFalse(PermissionArguments.isPermissionArgument("/enable_permissions "));
        assertFalse(PermissionArguments.isPermissionArgument("/enable_permissions=yes"));
        assertFalse(PermissionArguments.isPermissionArgument("/config"));
        assertFalse(PermissionArguments.isPermissionArgument("/home/user/JmriConfig3.xml"));
    }

    @Test
    public void testPermissionArgumentIsNotConfigurationFilename() {
        for (String argument : new String[]{"/enable_permissions", "/disable_permissions", "/ENABLE_PERMISSIONS"}) {
            System.clearProperty(CONFIGURATION_FILENAME_PROPERTY);
            AppsBase.setConfigFilename(DEFAULT_FILENAME, new String[]{argument});
            assertEquals(DEFAULT_FILENAME, AppsBase.getConfigFileName(),
                    "The default configuration file is used with " + argument);
        }
    }

    @Test
    public void testPermissionArgumentWithConfigurationFilename() {
        AppsBase.setConfigFilename(DEFAULT_FILENAME, new String[]{"/enable_permissions", "config=Other.xml"});
        assertEquals("Other.xml", AppsBase.getConfigFileName());
    }

    @Test
    public void testConfigurationFilenameBeforePermissionArgument() {
        AppsBase.setConfigFilename(DEFAULT_FILENAME, new String[]{"Other.xml", "/enable_permissions"});
        assertEquals("Other.xml", AppsBase.getConfigFileName());
    }

    @Test
    public void testAbsoluteConfigurationFilenameIsStillAccepted() {
        AppsBase.setConfigFilename(DEFAULT_FILENAME, new String[]{"/home/user/Other.xml"});
        assertEquals("/home/user/Other.xml", AppsBase.getConfigFileName());
    }

    @Test
    public void testApplyEnable() throws IOException {
        PermissionArguments.apply(new String[]{"/enable_permissions"});
        assertTrue(InstanceManager.getDefault(PermissionManager.class).isEnabled());
        assertEquals("yes", storedSetting());
    }

    @Test
    public void testApplyEnableInOtherCase() throws IOException {
        PermissionArguments.apply(new String[]{"/Enable_PERMISSIONS"});
        assertEquals("yes", storedSetting());
    }

    @Test
    public void testApplyDisableWhenEnabled() throws IOException {
        PermissionArguments.apply(new String[]{"/enable_permissions"});
        // Nobody is logged in. The permission system is on, so a guest user has no permission to turn it off.
        JUnitUtil.resetInstanceManager();
        assertTrue(InstanceManager.getDefault(PermissionManager.class).isEnabled(), "The system loads the setting");

        PermissionArguments.apply(new String[]{"/disable_permissions"});
        assertFalse(InstanceManager.getDefault(PermissionManager.class).isEnabled());
        assertEquals("no", storedSetting());
    }

    @Test
    public void testApplyWithOtherArguments() throws IOException {
        PermissionArguments.apply(new String[]{"--profile=Test", "/enable_permissions", "config=Other.xml"});
        assertEquals("yes", storedSetting());
    }

    @Test
    public void testApplyBothArguments() {
        PermissionArguments.apply(new String[]{"/enable_permissions", "/disable_permissions"});
        JUnitAppender.assertErrorMessage("The arguments /enable_permissions and /disable_permissions are both present."
                + " The setting of the permission system does not change.");
        assertFalse(InstanceManager.getDefault(PermissionManager.class).isEnabled());
        assertFalse(Files.exists(settingsFile()), "The settings file is not written");
    }

    @Test
    public void testApplyBothArgumentsKeepsEnabledSetting() throws IOException {
        PermissionArguments.apply(new String[]{"/enable_permissions"});
        JUnitUtil.resetInstanceManager();

        PermissionArguments.apply(new String[]{"/DISABLE_PERMISSIONS", "/enable_permissions"});
        JUnitAppender.assertErrorMessage("The arguments /enable_permissions and /disable_permissions are both present."
                + " The setting of the permission system does not change.");
        assertTrue(InstanceManager.getDefault(PermissionManager.class).isEnabled());
        assertEquals("yes", storedSetting());
    }

    @Test
    public void testApplyWithoutPermissionArgument() {
        PermissionArguments.apply(new String[]{});
        PermissionArguments.apply(new String[]{"--profile=Test"});
        PermissionArguments.apply(null);
        assertFalse(Files.exists(settingsFile()), "The settings file is not written");
    }

    private Path settingsFile() {
        return preferencesDirectory.resolve(".permissions.xml");
    }

    /**
     * Read the stored setting of the permission system.
     *
     * @return the text of the element Enabled in the settings
     */
    private String storedSetting() throws IOException {
        String content = Files.readString(settingsFile());
        int start = content.indexOf("<Enabled>") + "<Enabled>".length();
        return content.substring(start, content.indexOf("</Enabled>", start));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        savedPreferencesDirectory = System.getProperty("jmri.prefsdir");
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        savedConfigurationFilename = System.getProperty(CONFIGURATION_FILENAME_PROPERTY);
        System.clearProperty(CONFIGURATION_FILENAME_PROPERTY);
    }

    @AfterEach
    public void tearDown() {
        if (savedPreferencesDirectory != null) {
            System.setProperty("jmri.prefsdir", savedPreferencesDirectory);
        } else {
            System.clearProperty("jmri.prefsdir");
        }
        if (savedConfigurationFilename != null) {
            System.setProperty(CONFIGURATION_FILENAME_PROPERTY, savedConfigurationFilename);
        } else {
            System.clearProperty(CONFIGURATION_FILENAME_PROPERTY);
        }
        JUnitUtil.tearDown();
    }

}
