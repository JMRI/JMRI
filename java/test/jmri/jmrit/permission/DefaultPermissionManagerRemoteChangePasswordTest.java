package jmri.jmrit.permission;

import java.io.File;
import java.util.Locale;
import java.util.Set;

import jmri.BooleanPermission;
import jmri.PermissionsSystemAdmin;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link DefaultPermissionManager#remoteChangePassword}.
 * Each test uses a profile in a temporary folder.
 */
public class DefaultPermissionManagerRemoteChangePasswordTest {

    private static final String USER = "operator";
    private static final String OLD_PASSWORD = "old-password";
    private static final String NEW_PASSWORD = "new-password";

    private DefaultPermissionManager manager;
    private String previousPreferencesDirectory;

    /**
     * Add a user with the standard user role and log the user in.
     *
     * @return the session ID
     */
    private String loginStandardUser() throws Exception {
        DefaultUser user = (DefaultUser) manager.addUser(USER, OLD_PASSWORD);
        user.setRoles(Set.of(DefaultRole.ROLE_STANDARD_USER));
        return login(USER, OLD_PASSWORD);
    }

    private String login(String userName, String password) {
        StringBuilder sessionId = new StringBuilder();
        assertTrue(manager.remoteLogin(sessionId, Locale.ENGLISH, userName, password));
        return sessionId.toString();
    }

    private boolean canLogin(DefaultPermissionManager checkedManager, String password) {
        return checkedManager.remoteLogin(new StringBuilder(), Locale.ENGLISH, USER, password);
    }

    @Test
    public void testChangeWithCorrectOldPassword() throws Exception {
        String sessionId = loginStandardUser();

        assertTrue(manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        assertTrue(canLogin(manager, NEW_PASSWORD));
        assertFalse(canLogin(manager, OLD_PASSWORD));
        assertTrue(manager.isRemotelyLoggedIn(sessionId), "The session stays logged in");
    }

    @Test
    public void testChangeSavesTheSettings() throws Exception {
        String sessionId = loginStandardUser();
        assertTrue(manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        DefaultPermissionManager reloaded = new DefaultPermissionManager().init();

        assertTrue(canLogin(reloaded, NEW_PASSWORD), "The new password is in the saved settings");
        assertFalse(canLogin(reloaded, OLD_PASSWORD), "The old password is not in the saved settings");
    }

    @Test
    public void testWrongOldPassword() throws Exception {
        String sessionId = loginStandardUser();

        assertFalse(manager.remoteChangePassword(sessionId, NEW_PASSWORD, "wrong-password"));

        assertTrue(canLogin(manager, OLD_PASSWORD));
        assertFalse(canLogin(manager, NEW_PASSWORD));
        assertFalse(new File(jmri.util.FileUtil.getPreferencesPath() + ".permissions.xml").exists(),
                "A refused change does not save the settings");
        jmri.util.JUnitAppender.assertWarnMessage("The old password of user " + USER + " is wrong");
    }

    @Test
    public void testUnknownSession() throws Exception {
        loginStandardUser();

        assertFalse(manager.remoteChangePassword("unknown-session", NEW_PASSWORD, OLD_PASSWORD));
        assertFalse(manager.remoteChangePassword(null, NEW_PASSWORD, OLD_PASSWORD));
        assertFalse(manager.remoteChangePassword("", NEW_PASSWORD, OLD_PASSWORD));
        assertFalse(manager.remoteChangePassword("  ", NEW_PASSWORD, OLD_PASSWORD));

        assertTrue(canLogin(manager, OLD_PASSWORD));
    }

    @Test
    public void testLoggedOutSession() throws Exception {
        String sessionId = loginStandardUser();
        manager.remoteLogout(sessionId);

        assertFalse(manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        assertTrue(canLogin(manager, OLD_PASSWORD));
    }

    @Test
    public void testUserWithoutPermission() throws Exception {
        DefaultUser user = (DefaultUser) manager.addUser(USER, OLD_PASSWORD);
        DefaultRole role = new DefaultRole("No password change");
        role.setPermissionWithoutCheck(PermissionsSystemAdmin.PERMISSION_EDIT_OWN_PASSWORD,
                BooleanPermission.BooleanValue.FALSE);
        user.setRoles(Set.of(role));
        String sessionId = login(USER, OLD_PASSWORD);

        assertFalse(manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        assertTrue(canLogin(manager, OLD_PASSWORD));
        assertFalse(canLogin(manager, NEW_PASSWORD));
        jmri.util.JUnitAppender.assertWarnMessage("User " + USER + " does not have the permission to change its own password");
    }

    @Test
    public void testPermissionSystemDisabled() throws Exception {
        String sessionId = loginStandardUser();
        manager.setEnabled(false);

        assertFalse(manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        assertTrue(canLogin(manager, OLD_PASSWORD));
    }

    @Test
    public void testEmptyNewPasswordNotAllowed() throws Exception {
        String sessionId = loginStandardUser();

        assertFalse(manager.remoteChangePassword(sessionId, "", OLD_PASSWORD));
        assertFalse(manager.remoteChangePassword(sessionId, "   ", OLD_PASSWORD));

        assertTrue(canLogin(manager, OLD_PASSWORD));
    }

    @Test
    public void testEmptyNewPasswordAllowed() throws Exception {
        String sessionId = loginStandardUser();
        manager.setAllowEmptyPasswords(true);

        assertTrue(manager.remoteChangePassword(sessionId, "", OLD_PASSWORD));

        assertTrue(canLogin(manager, ""));
    }

    @Test
    public void testChangeEndsTheOtherSessionsOfTheUser() throws Exception {
        String sessionId = loginStandardUser();
        String otherSessionOfUser = login(USER, OLD_PASSWORD);
        manager.addUser("other", "other-password");
        String sessionOfOtherUser = login("other", "other-password");

        assertTrue(manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        assertTrue(manager.isRemotelyLoggedIn(sessionId), "The session of the call stays logged in");
        assertFalse(manager.isRemotelyLoggedIn(otherSessionOfUser), "The other session of the user ends");
        assertTrue(manager.isRemotelyLoggedIn(sessionOfOtherUser), "The session of another user stays");
    }

    @Test
    public void testRefusedChangeKeepsTheOtherSessions() throws Exception {
        String sessionId = loginStandardUser();
        String otherSessionOfUser = login(USER, OLD_PASSWORD);

        assertFalse(manager.remoteChangePassword(sessionId, NEW_PASSWORD, "wrong-password"));

        assertTrue(manager.isRemotelyLoggedIn(otherSessionOfUser));
        jmri.util.JUnitAppender.assertWarnMessage("The old password of user " + USER + " is wrong");
    }

    @Test
    public void testSessionOfRemovedUser() throws Exception {
        String sessionId = loginStandardUser();
        manager.removeUser(USER);

        assertFalse(manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        assertFalse(manager.isRemotelyLoggedIn(sessionId), "The manager ends the stale session");
    }

    @Test
    public void testSessionOfReplacedUser() throws Exception {
        String sessionId = loginStandardUser();
        manager.removeUser(USER);
        DefaultUser replacement = (DefaultUser) manager.addUser(USER, OLD_PASSWORD);
        replacement.setRoles(Set.of(DefaultRole.ROLE_STANDARD_USER));

        assertFalse(manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        assertTrue(canLogin(manager, OLD_PASSWORD));
        assertFalse(manager.isRemotelyLoggedIn(sessionId), "The manager ends the stale session");
    }

    @Test
    public void testSaveFailureKeepsTheOldPassword(@TempDir File preferences) throws Exception {
        String sessionId = loginStandardUser();
        String otherSessionOfUser = login(USER, OLD_PASSWORD);
        // a folder in place of the settings file makes the save fail
        File settings = new File(preferences, ".permissions.xml");
        assertTrue(settings.mkdir());
        System.setProperty("jmri.prefsdir", preferences.getAbsolutePath());

        java.io.UncheckedIOException ex = assertThrows(java.io.UncheckedIOException.class,
                () -> manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        assertInstanceOf(java.io.IOException.class, ex.getCause());
        assertFalse(ex.getMessage().contains(NEW_PASSWORD), "The message has no password");
        assertTrue(canLogin(manager, OLD_PASSWORD), "The old password is restored");
        assertFalse(canLogin(manager, NEW_PASSWORD));
        assertTrue(manager.isRemotelyLoggedIn(otherSessionOfUser), "No session ends if the save fails");
        jmri.util.JUnitAppender.assertErrorMessageStartsWith("FileNotFound error writing file: ");
    }

    @Test
    public void testRuntimeExceptionDuringSaveKeepsTheOldPassword() throws Exception {
        // a manager that fails while it builds the settings, for example in the XML code
        manager = new DefaultPermissionManager() {
            @Override
            synchronized void storePermissionSettingsOrThrow() {
                throw new IllegalStateException("test failure");
            }
        }.init();
        manager.setEnabled(true);
        String sessionId = loginStandardUser();
        String otherSessionOfUser = login(USER, OLD_PASSWORD);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> manager.remoteChangePassword(sessionId, NEW_PASSWORD, OLD_PASSWORD));

        assertEquals("test failure", ex.getCause().getMessage());
        assertTrue(canLogin(manager, OLD_PASSWORD), "The old password is restored");
        assertFalse(canLogin(manager, NEW_PASSWORD));
        assertTrue(manager.isRemotelyLoggedIn(otherSessionOfUser), "No session ends if the save fails");
        jmri.util.JUnitAppender.assertErrorMessage(
                "The permission settings are not saved. The password of user " + USER + " is not changed.");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) {
        JUnitUtil.setUp();
        // The permission settings file is in the preferences directory. Use the temporary folder for it.
        previousPreferencesDirectory = System.getProperty("jmri.prefsdir");
        System.setProperty("jmri.prefsdir", folder.getAbsolutePath());
        JUnitUtil.resetProfileManager(folder);
        manager = new DefaultPermissionManager().init();
        manager.setEnabled(true);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
        if (previousPreferencesDirectory == null) {
            System.clearProperty("jmri.prefsdir");
        } else {
            System.setProperty("jmri.prefsdir", previousPreferencesDirectory);
        }
    }

}
