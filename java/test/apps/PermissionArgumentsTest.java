package apps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import jmri.InstanceManager;
import jmri.PermissionManager;
import jmri.jmrit.permission.DefaultPermissionManager;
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
    private static final String NOT_DEFAULT_PASSWORD = "not the default password";
    private static final String BOTH_ARGUMENTS_MESSAGE =
            "The arguments /enable_permissions and /disable_permissions are both present."
                    + " The setting of the permission system does not change.";
    private static final String DEFAULT_PASSWORD_MESSAGE =
            "The administrator user has the default password. Anybody who knows it has full access."
                    + " Change the password in the Permissions preferences.";

    private String savedConfigurationFilename;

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
    public void testOnlyPermissionArgumentsGiveDefaultConfigurationFilename() {
        AppsBase.setConfigFilename(DEFAULT_FILENAME, new String[]{"/enable_permissions", "/disable_permissions"});
        assertEquals(DEFAULT_FILENAME, AppsBase.getConfigFileName());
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
    public void testConfigurationFilenameAfterPermissionArgument() {
        AppsBase.setConfigFilename(DEFAULT_FILENAME, new String[]{"/enable_permissions", "Other.xml"});
        assertEquals("Other.xml", AppsBase.getConfigFileName());
    }

    @Test
    public void testOptionAfterPermissionArgumentIsNotConfigurationFilename() {
        AppsBase.setConfigFilename(DEFAULT_FILENAME, new String[]{"/enable_permissions", "--profile=Test"});
        assertEquals(DEFAULT_FILENAME, AppsBase.getConfigFileName());
    }

    @Test
    public void testAbsoluteConfigurationFilenameIsStillAccepted() {
        AppsBase.setConfigFilename(DEFAULT_FILENAME, new String[]{"/home/user/Other.xml"});
        assertEquals("/home/user/Other.xml", AppsBase.getConfigFileName());
    }

    @Test
    public void testApplicationWithoutPermissionArgumentsKeepsConfigurationFilename() {
        for (String argument : new String[]{"/enable_permissions", "/DISABLE_permissions"}) {
            System.clearProperty(CONFIGURATION_FILENAME_PROPERTY);
            Apps.setConfigFilename("PanelProConfig2.properties", new String[]{argument});
            JUnitAppender.assertWarnMessage("This application does not accept the argument " + argument
                    + ". The permission system does not change."
                    + " Use the Permissions preferences to turn it on or off.");
            assertEquals("PanelProConfig2.properties", Apps.getConfigFileName(),
                    "The default configuration file is used with " + argument);
            assertEquals("PanelProConfig2.properties", System.getProperty(CONFIGURATION_FILENAME_PROPERTY));
        }
    }

    @Test
    public void testApplicationWithoutPermissionArgumentsUsesFilenameAfterThem() {
        Apps.setConfigFilename("PanelProConfig2.properties", new String[]{"/enable_permissions", "Other.xml"});
        JUnitAppender.assertWarnMessage("This application does not accept the argument /enable_permissions."
                + " The permission system does not change. Use the Permissions preferences to turn it on or off.");
        assertEquals("Other.xml", Apps.getConfigFileName());
    }

    @Test
    public void testApplicationWithoutPermissionArgumentsKeepsFilenameBeforeThem() {
        Apps.setConfigFilename("PanelProConfig2.properties", new String[]{"Other.xml", "/enable_permissions"});
        JUnitAppender.assertWarnMessage("This application does not accept the argument /enable_permissions."
                + " The permission system does not change. Use the Permissions preferences to turn it on or off.");
        assertEquals("Other.xml", Apps.getConfigFileName());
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
    public void testApplyEnableWithDefaultAdminPassword() throws IOException {
        setAdminPassword(preferencesDirectory, "jmri");
        PermissionArguments.apply(new String[]{"/enable_permissions"});
        JUnitAppender.assertWarnMessage(DEFAULT_PASSWORD_MESSAGE);
        assertEquals("yes", storedSetting());
    }

    @Test
    public void testApplyDisableWithDefaultAdminPasswordDoesNotWarn() throws IOException {
        setAdminPassword(preferencesDirectory, "jmri");
        PermissionArguments.apply(new String[]{"/disable_permissions"});
        // The JUnit framework fails the test at the end if the application logged a warning
        assertFalse(InstanceManager.getDefault(PermissionManager.class).isEnabled());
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
    public void testApplyWithoutChangeDoesNotWriteSettingsFile() throws IOException {
        PermissionArguments.apply(new String[]{"/enable_permissions"});
        FileTime oldTime = FileTime.fromMillis(1_000_000_000L);
        Files.setLastModifiedTime(settingsFile(), oldTime);
        JUnitUtil.resetInstanceManager();

        PermissionArguments.apply(new String[]{"/enable_permissions"});
        assertEquals(oldTime, Files.getLastModifiedTime(settingsFile()));
        assertTrue(InstanceManager.getDefault(PermissionManager.class).isEnabled());
    }

    @Test
    public void testApplyWithDamagedSettingsFile() throws IOException {
        String damagedContent = "<Permissions><Settings><Enabled>yes</Enabled>";
        Files.writeString(settingsFile(), damagedContent);
        JUnitUtil.resetInstanceManager();
        InstanceManager.getDefault(PermissionManager.class);
        JUnitAppender.assertErrorMessage("Exception during loading of permissions");

        PermissionArguments.apply(new String[]{"/disable_permissions"});
        JUnitAppender.assertErrorMessage("The permissions settings file did not load. The permission system is off."
                + " JMRI did not change the setting and did not write the file."
                + " Repair or remove the file, then start JMRI again.");
        assertEquals(damagedContent, Files.readString(settingsFile()), "The damaged file is not replaced");
    }

    @Test
    public void testApplyWithOtherArguments() throws IOException {
        PermissionArguments.apply(new String[]{"--profile=Test", "/enable_permissions", "config=Other.xml"});
        assertEquals("yes", storedSetting());
    }

    @Test
    public void testApplyBothArguments() {
        PermissionArguments.apply(new String[]{"/enable_permissions", "/disable_permissions"});
        JUnitAppender.assertErrorMessage(BOTH_ARGUMENTS_MESSAGE);
        assertFalse(InstanceManager.getDefault(PermissionManager.class).isEnabled());
        assertFalse(Files.exists(settingsFile()), "The settings file is not written");
    }

    @Test
    public void testApplyBothArgumentsKeepsEnabledSetting() throws IOException {
        PermissionArguments.apply(new String[]{"/enable_permissions"});
        JUnitUtil.resetInstanceManager();

        PermissionArguments.apply(new String[]{"/DISABLE_PERMISSIONS", "/enable_permissions"});
        JUnitAppender.assertErrorMessage(BOTH_ARGUMENTS_MESSAGE);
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

    @Test
    public void testApplyWithOtherPermissionManager() {
        PermissionManager other = org.mockito.Mockito.mock(PermissionManager.class);
        InstanceManager.setDefault(PermissionManager.class, other);

        PermissionArguments.apply(new String[]{"/enable_permissions"});
        JUnitAppender.assertErrorMessage("The permission manager " + other.getClass().getName()
                + " does not support the argument /enable_permissions.");
        org.mockito.Mockito.verify(other, org.mockito.Mockito.never()).setEnabled(org.mockito.ArgumentMatchers.anyBoolean());
        org.mockito.Mockito.verify(other, org.mockito.Mockito.never()).storePermissionSettings();
        assertFalse(Files.exists(settingsFile()), "The settings file is not written");
    }

    /**
     * Set the password of the administrator user. All permission managers share this user, so the method
     * works with a new permission manager that has the default settings, which turn the permission system off.
     * The method deletes the settings file and resets the {@link InstanceManager}.
     *
     * @param directory the preferences directory, as set in the system property jmri.prefsdir
     * @param password  the new password
     * @throws IOException if the method cannot delete the settings file
     */
    static void setAdminPassword(Path directory, String password) throws IOException {
        Files.deleteIfExists(directory.resolve(".permissions.xml"));
        JUnitUtil.resetInstanceManager();
        DefaultPermissionManager manager =
                (DefaultPermissionManager) InstanceManager.getDefault(PermissionManager.class);
        manager.getUsers().stream().filter(user -> "admin".equals(user.getUserName()))
                .forEach(user -> user.setPassword(password));
        JUnitUtil.resetInstanceManager();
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
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        // JUnitUtil.setUp() resets the system property jmri.prefsdir at the start of the next test
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        savedConfigurationFilename = System.getProperty(CONFIGURATION_FILENAME_PROPERTY);
        System.clearProperty(CONFIGURATION_FILENAME_PROPERTY);
        // A default password makes the application log a warning, so most tests use another password
        setAdminPassword(preferencesDirectory, NOT_DEFAULT_PASSWORD);
    }

    @AfterEach
    public void tearDown() throws IOException {
        setAdminPassword(preferencesDirectory, "jmri");
        if (savedConfigurationFilename != null) {
            System.setProperty(CONFIGURATION_FILENAME_PROPERTY, savedConfigurationFilename);
        } else {
            System.clearProperty(CONFIGURATION_FILENAME_PROPERTY);
        }
        JUnitUtil.tearDown();
    }

}
