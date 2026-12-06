package apps;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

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

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        savedConfigurationFilename = System.getProperty(CONFIGURATION_FILENAME_PROPERTY);
        System.clearProperty(CONFIGURATION_FILENAME_PROPERTY);
    }

    @AfterEach
    public void tearDown() {
        if (savedConfigurationFilename != null) {
            System.setProperty(CONFIGURATION_FILENAME_PROPERTY, savedConfigurationFilename);
        } else {
            System.clearProperty(CONFIGURATION_FILENAME_PROPERTY);
        }
        JUnitUtil.tearDown();
    }

}
