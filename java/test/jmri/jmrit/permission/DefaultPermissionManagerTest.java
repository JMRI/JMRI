package jmri.jmrit.permission;

import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Tests for DefaultPermissionManager session management.
 *
 * @author Ralf Lang
 * @author JMRI Community (C) 2026
 */
public class DefaultPermissionManagerTest {

    private static final String UNREADABLE_SETTINGS_MESSAGE =
            "The permissions settings file did not load. The permission system is off."
                    + " JMRI did not change the setting and did not write the file."
                    + " Repair or remove the file, then start JMRI again.";

    /** 128 random bits in the URL-safe Base64 alphabet, without padding. */
    private static final String SESSION_ID_FORMAT = "[A-Za-z0-9_-]{22}";

    private DefaultPermissionManager manager;

    /**
     * Test successful remote login with valid credentials.
     */
    @Test
    public void testRemoteLoginSuccess() throws Exception {
        // Add a test user
        manager.addUser("testuser", "testpass");

        // Attempt remote login
        StringBuilder sessionId = new StringBuilder();
        boolean result = manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "testpass");

        assertTrue(result, "Remote login should succeed with valid credentials");
        assertNotNull(sessionId.toString(), "Session ID should not be null");
        assertFalse(sessionId.toString().isBlank(), "Session ID should not be empty or whitespace-only");
        assertTrue(sessionId.toString().matches(SESSION_ID_FORMAT),
                "Session ID should be 22 URL-safe characters: " + sessionId);
    }

    /**
     * Test remote login with invalid password.
     */
    @Test
    public void testRemoteLoginInvalidPassword() throws Exception {
        // Add a test user
        manager.addUser("testuser", "testpass");

        // Attempt remote login with wrong password
        StringBuilder sessionId = new StringBuilder();
        boolean result = manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "wrongpass");

        assertFalse(result, "Remote login should fail with invalid password");
        assertEquals(0, sessionId.length(), "Session ID should be empty on failed login");
    }

    /**
     * Test remote login with non-existent user.
     */
    @Test
    public void testRemoteLoginNonExistentUser() {
        // Attempt remote login with non-existent user
        StringBuilder sessionId = new StringBuilder();
        boolean result = manager.remoteLogin(sessionId, Locale.getDefault(), "nonexistent", "anypass");

        assertFalse(result, "Remote login should fail for non-existent user");
        assertEquals(0, sessionId.length(), "Session ID should be empty on failed login");
    }

    /**
     * Test that session ID is stored and can be verified.
     */
    @Test
    public void testRemoteSessionStorage() throws Exception {
        // Add a test user and login
        manager.addUser("testuser", "testpass");
        StringBuilder sessionId = new StringBuilder();
        manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "testpass");

        // Verify the session is stored
        assertTrue(manager.isRemotelyLoggedIn(sessionId.toString()),
                "Session should be marked as logged in");
    }

    /**
     * Test that invalid session ID is not recognized.
     */
    @Test
    public void testInvalidSessionNotLoggedIn() {
        assertFalse(manager.isRemotelyLoggedIn("invalid-session-id"),
                "Invalid session should not be recognized as logged in");
        assertFalse(manager.isRemotelyLoggedIn(null),
                "Null session should not be recognized as logged in");
        assertFalse(manager.isRemotelyLoggedIn(""),
                "Empty session should not be recognized as logged in");
        assertFalse(manager.isRemotelyLoggedIn("   "),
                "Blank session should not be recognized as logged in");
    }

    /**
     * Test remote logout removes the session.
     */
    @Test
    public void testRemoteLogout() throws Exception {
        // Add a test user and login
        manager.addUser("testuser", "testpass");
        StringBuilder sessionId = new StringBuilder();
        manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "testpass");

        // Verify session exists
        assertTrue(manager.isRemotelyLoggedIn(sessionId.toString()),
                "Session should exist before logout");

        // Logout
        manager.remoteLogout(sessionId.toString());

        // Verify session is removed
        assertFalse(manager.isRemotelyLoggedIn(sessionId.toString()),
                "Session should be removed after logout");
    }

    /**
     * Test remote logout with invalid session IDs (should not throw exception).
     */
    @Test
    public void testRemoteLogoutInvalidSessions() {
        // These should not throw exceptions
        assertDoesNotThrow(() -> manager.remoteLogout(null),
                "Logout with null session should not throw");
        assertDoesNotThrow(() -> manager.remoteLogout(""),
                "Logout with empty session should not throw");
        assertDoesNotThrow(() -> manager.remoteLogout("   "),
                "Logout with blank session should not throw");
        assertDoesNotThrow(() -> manager.remoteLogout("nonexistent-session"),
                "Logout with non-existent session should not throw");
    }

    /**
     * Test multiple simultaneous remote sessions for different users.
     */
    @Test
    public void testMultipleRemoteSessions() throws Exception {
        // Add multiple users
        manager.addUser("user1", "pass1");
        manager.addUser("user2", "pass2");

        // Login both users
        StringBuilder sessionId1 = new StringBuilder();
        StringBuilder sessionId2 = new StringBuilder();
        manager.remoteLogin(sessionId1, Locale.getDefault(), "user1", "pass1");
        manager.remoteLogin(sessionId2, Locale.getDefault(), "user2", "pass2");

        // Verify both sessions exist
        assertTrue(manager.isRemotelyLoggedIn(sessionId1.toString()),
                "User1 session should exist");
        assertTrue(manager.isRemotelyLoggedIn(sessionId2.toString()),
                "User2 session should exist");

        // Sessions should be different
        assertNotEquals(sessionId1.toString(), sessionId2.toString(),
                "Different users should have different session IDs");

        // Logout user1
        manager.remoteLogout(sessionId1.toString());

        // Verify user1 session removed but user2 session still exists
        assertFalse(manager.isRemotelyLoggedIn(sessionId1.toString()),
                "User1 session should be removed");
        assertTrue(manager.isRemotelyLoggedIn(sessionId2.toString()),
                "User2 session should still exist");
    }

    /**
     * Test that session IDs are generated uniquely.
     * Note: This test verifies uniqueness for multiple logins,
     * but does not test cryptographic randomness.
     */
    @Test
    public void testSessionIdUniqueness() throws Exception {
        manager.addUser("testuser", "testpass");

        // Generate multiple session IDs
        StringBuilder sessionId1 = new StringBuilder();
        StringBuilder sessionId2 = new StringBuilder();
        StringBuilder sessionId3 = new StringBuilder();

        manager.remoteLogin(sessionId1, Locale.getDefault(), "testuser", "testpass");
        manager.remoteLogout(sessionId1.toString());

        manager.remoteLogin(sessionId2, Locale.getDefault(), "testuser", "testpass");
        manager.remoteLogout(sessionId2.toString());

        manager.remoteLogin(sessionId3, Locale.getDefault(), "testuser", "testpass");

        // Verify all session IDs are different
        assertNotEquals(sessionId1.toString(), sessionId2.toString(),
                "Consecutive session IDs should be different");
        assertNotEquals(sessionId2.toString(), sessionId3.toString(),
                "Consecutive session IDs should be different");
        assertNotEquals(sessionId1.toString(), sessionId3.toString(),
                "Consecutive session IDs should be different");
    }

    /**
     * Test that no session ID is given twice, and that every one has the same format.
     */
    @Test
    public void testSessionIdsDoNotRepeat() throws Exception {
        manager.addUser("testuser", "testpass");

        Set<String> sessionIds = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            StringBuilder sessionId = new StringBuilder();
            assertTrue(manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "testpass"));
            assertTrue(sessionId.toString().matches(SESSION_ID_FORMAT), "Session ID format: " + sessionId);
            assertTrue(sessionIds.add(sessionId.toString()), "Session ID should not repeat: " + sessionId);
        }
    }

    /**
     * Test that a login does not keep a session ID that the caller passes in. Someone else may have chosen that ID
     * (session fixation), so it must not become the ID of a logged in session.
     */
    @Test
    public void testRemoteLoginWithPreExistingSessionId() throws Exception {
        manager.addUser("testuser", "testpass");

        // Provide a pre-existing session ID
        StringBuilder sessionId = new StringBuilder("my-custom-session-id");
        boolean result = manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "testpass");

        assertTrue(result, "Remote login should succeed");
        assertTrue(sessionId.toString().matches(SESSION_ID_FORMAT),
                "Pre-existing session ID should be replaced by a new one: " + sessionId);
        assertTrue(manager.isRemotelyLoggedIn(sessionId.toString()),
                "New session ID should be registered");
        assertFalse(manager.isRemotelyLoggedIn("my-custom-session-id"),
                "Pre-existing session ID should not be registered");
    }

    /**
     * Test that a login with the ID of a logged in session ends that session and no other.
     */
    @Test
    public void testRemoteLoginAgainEndsOldSession() throws Exception {
        manager.addUser("testuser", "testpass");
        StringBuilder otherSessionId = new StringBuilder();
        manager.remoteLogin(otherSessionId, Locale.getDefault(), "testuser", "testpass");
        StringBuilder sessionId = new StringBuilder();
        manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "testpass");
        String oldSessionId = sessionId.toString();

        assertTrue(manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "testpass"));

        assertNotEquals(oldSessionId, sessionId.toString(), "A new login should give a new session ID");
        assertTrue(manager.isRemotelyLoggedIn(sessionId.toString()), "The new session should exist");
        assertFalse(manager.isRemotelyLoggedIn(oldSessionId), "The old session should be removed");
        assertTrue(manager.isRemotelyLoggedIn(otherSessionId.toString()), "The other session should still exist");
    }

    /**
     * Test that a failed login changes neither the session ID of the caller nor its session.
     */
    @Test
    public void testFailedRemoteLoginKeepsSession() throws Exception {
        manager.addUser("testuser", "testpass");
        StringBuilder sessionId = new StringBuilder();
        manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "testpass");
        String oldSessionId = sessionId.toString();

        assertFalse(manager.remoteLogin(sessionId, Locale.getDefault(), "testuser", "wrongpass"));

        assertEquals(oldSessionId, sessionId.toString(), "The session ID should not change");
        assertTrue(manager.isRemotelyLoggedIn(oldSessionId), "The session should still exist");
    }

    /**
     * Test that guest user cannot login remotely.
     * Guest user has null password which should cause login to fail safely.
     */
    @Test
    public void testGuestUserCannotLoginRemotely() {
        StringBuilder sessionId = new StringBuilder();

        // Guest user login should fail (guest has null password)
        // This may throw NPE or return false depending on implementation
        // We just verify that no session is created
        try {
            boolean result = manager.remoteLogin(sessionId, Locale.getDefault(), "guest", "anypassword");
            assertFalse(result, "Guest user should not be able to login remotely");
        } catch (NullPointerException e) {
            // Expected - guest user has null password which causes NPE in checkPassword
            // This is acceptable behavior - guest cannot login remotely
        }

        // Verify no session was created for guest
        assertFalse(manager.isRemotelyLoggedIn(sessionId.toString()),
                "No session should be created for guest user");
    }

    /**
     * Test same user can have multiple remote sessions simultaneously.
     */
    @Test
    public void testSameUserMultipleSessions() throws Exception {
        manager.addUser("testuser", "testpass");

        // Login same user twice with different sessions
        StringBuilder sessionId1 = new StringBuilder();
        StringBuilder sessionId2 = new StringBuilder();

        manager.remoteLogin(sessionId1, Locale.getDefault(), "testuser", "testpass");
        manager.remoteLogin(sessionId2, Locale.getDefault(), "testuser", "testpass");

        // Both sessions should be valid
        assertTrue(manager.isRemotelyLoggedIn(sessionId1.toString()),
                "First session should be valid");
        assertTrue(manager.isRemotelyLoggedIn(sessionId2.toString()),
                "Second session should be valid");

        // Logout one session
        manager.remoteLogout(sessionId1.toString());

        // First session should be invalid, second should still be valid
        assertFalse(manager.isRemotelyLoggedIn(sessionId1.toString()),
                "First session should be invalidated");
        assertTrue(manager.isRemotelyLoggedIn(sessionId2.toString()),
                "Second session should still be valid");
    }

    /**
     * Every role knows every permission as soon as init() returns, before anything else runs on the layout thread
     * (Swing thread), and so does a copy made then. A role read from the permissions file with no permissions stored
     * shows it: only the fill-in in init() gives it them. Run on that thread, so a fill-in posted to it would not have
     * run yet.
     */
    @Test
    public void testRolesKnowEveryPermissionOnceInitialised() throws java.io.IOException {
        java.io.File file = new java.io.File(jmri.util.FileUtil.getPreferencesPath() + ".permissions.xml");
        java.nio.file.Files.writeString(file.toPath(), "<Permissions><Settings><Enabled>no</Enabled>"
                + "<AllowEmptyPasswords>no</AllowEmptyPasswords></Settings>"
                + "<Roles><Role><Name>Signalman</Name><Permissions/></Role></Roles><Users/></Permissions>");
        java.util.List<String> missing = new java.util.ArrayList<>();
        try {
            jmri.util.ThreadingUtil.runOnGUI(() -> {
                DefaultPermissionManager m = new DefaultPermissionManager().init();
                for (DefaultPermissionManager each : new DefaultPermissionManager[]{m, m.getTemporaryInstance()}) {
                    jmri.Role signalman = each.getRoles().stream().filter(r -> "Signalman".equals(r.getName()))
                            .findFirst().orElseThrow();
                    for (jmri.PermissionOwner owner : each.getOwners()) {
                        for (jmri.Permission p : each.getPermissions(owner)) {
                            if (!signalman.getPermissions().containsKey(p)) {
                                missing.add(p.getName());
                            }
                        }
                    }
                }
            });
        } finally {
            assertTrue(file.delete());
        }
        assertTrue(missing.isEmpty(), "Signalman knows every permission at once; missing: " + missing);
    }

    /**
     * The method setEnabledAndStore() turns the permission system on and off, and stores the setting. It does this
     * also when the system is on and no user is logged in. The method setEnabled() does not turn the system off then.
     */
    @Test
    public void testSetEnabledAndStore(@TempDir Path preferencesDirectory) throws java.io.IOException {
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        Path settingsFile = preferencesDirectory.resolve(".permissions.xml");

        DefaultPermissionManager first = new DefaultPermissionManager().init();
        assertFalse(first.isEnabled(), "The permission system is off when no settings file exists");

        assertTrue(first.setEnabledAndStore(true));
        assertTrue(first.isEnabled());
        assertTrue(Files.readString(settingsFile).contains("<Enabled>yes</Enabled>"),
                "The settings file says that the permission system is on");
        assertTrue(new DefaultPermissionManager().init().isEnabled(),
                "A new permission manager loads the setting");

        DefaultPermissionManager second = new DefaultPermissionManager().init();
        assertTrue(second.setEnabledAndStore(false));
        assertFalse(second.isEnabled());
        assertTrue(Files.readString(settingsFile).contains("<Enabled>no</Enabled>"),
                "The settings file says that the permission system is off");
        assertFalse(new DefaultPermissionManager().init().isEnabled(),
                "A new permission manager loads the setting");
    }

    /**
     * The method setEnabledAndStore() does not write the settings file when the setting does not change.
     */
    @Test
    public void testSetEnabledAndStoreWithoutChange(@TempDir Path preferencesDirectory) throws java.io.IOException {
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        Path settingsFile = preferencesDirectory.resolve(".permissions.xml");

        DefaultPermissionManager disabled = new DefaultPermissionManager().init();
        assertTrue(disabled.setEnabledAndStore(false));
        assertFalse(Files.exists(settingsFile), "No file is written when the system is off already");

        assertTrue(disabled.setEnabledAndStore(true));
        FileTime oldTime = FileTime.fromMillis(1_000_000_000L);
        Files.setLastModifiedTime(settingsFile, oldTime);
        DefaultPermissionManager enabled = new DefaultPermissionManager().init();
        assertTrue(enabled.setEnabledAndStore(true));
        assertEquals(oldTime, Files.getLastModifiedTime(settingsFile),
                "The settings file is not written when the system is on already");
    }

    /**
     * The method setEnabledAndStore() does not replace a settings file that JMRI could not read.
     */
    @Test
    public void testSetEnabledAndStoreWithDamagedSettingsFile(@TempDir Path preferencesDirectory)
            throws java.io.IOException {
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        Path settingsFile = preferencesDirectory.resolve(".permissions.xml");
        String damagedContent = "<Permissions><Settings><Enabled>yes</Enabled>";
        Files.writeString(settingsFile, damagedContent);

        DefaultPermissionManager damaged = new DefaultPermissionManager().init();
        JUnitAppender.assertErrorMessage("Exception during loading of permissions");

        assertFalse(damaged.setEnabledAndStore(true));
        JUnitAppender.assertErrorMessage(UNREADABLE_SETTINGS_MESSAGE);
        assertFalse(damaged.setEnabledAndStore(false));
        JUnitAppender.assertErrorMessage(UNREADABLE_SETTINGS_MESSAGE);
        assertEquals(damagedContent, Files.readString(settingsFile), "The damaged file is not replaced");
        assertFalse(damaged.getTemporaryInstance().setEnabledAndStore(true), "A copy has the same protection");
        JUnitAppender.assertErrorMessage(UNREADABLE_SETTINGS_MESSAGE);
    }

    /**
     * The method setEnabledAndStore() does not change a settings file that JMRI cannot write. It does not change the
     * setting in memory either. It does this also when the requested setting equals the current setting.
     */
    @Test
    public void testSetEnabledAndStoreWithWriteProtectedSettingsFile(@TempDir Path preferencesDirectory)
            throws java.io.IOException {
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        Path settingsFile = preferencesDirectory.resolve(".permissions.xml");
        assertTrue(new DefaultPermissionManager().init().setEnabledAndStore(true));
        String content = Files.readString(settingsFile);

        DefaultPermissionManager enabled = new DefaultPermissionManager().init();
        assertTrue(enabled.isEnabled());
        makeReadOnly(settingsFile);
        try {
            assertFalse(enabled.setEnabledAndStore(false));
            JUnitAppender.assertWarnMessage(writeProtectedMessage("on"));
            assertTrue(enabled.isEnabled(), "The setting does not change in memory");

            assertFalse(enabled.setEnabledAndStore(true), "The file is protected also when the setting is the same");
            JUnitAppender.assertWarnMessage(writeProtectedMessage("on"));
            assertTrue(enabled.isEnabled());
        } finally {
            makeWritable(settingsFile);
        }
        assertEquals(content, Files.readString(settingsFile), "The file does not change");
    }

    /**
     * The method setEnabledAndStore() does not create a settings file in a directory that JMRI cannot write.
     */
    @Test
    public void testSetEnabledAndStoreWithWriteProtectedDirectory(@TempDir Path preferencesDirectory)
            throws java.io.IOException {
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        Path settingsFile = preferencesDirectory.resolve(".permissions.xml");
        DefaultPermissionManager disabled = new DefaultPermissionManager().init();
        assertFalse(disabled.isEnabled());
        makeReadOnly(preferencesDirectory);
        try {
            assertFalse(disabled.setEnabledAndStore(true));
            JUnitAppender.assertWarnMessage(writeProtectedMessage("off"));
            assertFalse(disabled.isEnabled(), "The setting does not change in memory");

            assertFalse(disabled.setEnabledAndStore(false), "The directory is protected also when the setting is the same");
            JUnitAppender.assertWarnMessage(writeProtectedMessage("off"));
        } finally {
            makeWritable(preferencesDirectory);
        }
        assertFalse(Files.exists(settingsFile), "JMRI does not create the file");
    }

    /**
     * Get the warning about a write protected settings file. Build the path as
     * DefaultPermissionManager does. FileUtil gives the canonical path, which
     * on Windows can differ from the path of the temporary directory, for
     * example a long user name instead of a short 8.3 name.
     *
     * @param state "on" or "off"
     * @return the expected warning
     */
    private static String writeProtectedMessage(String state) {
        return "The permission system is " + state + ". JMRI did not change the setting,"
                + " because the settings file "
                + new java.io.File(jmri.util.FileUtil.getPreferencesPath() + ".permissions.xml").getAbsolutePath()
                + " is write protected.";
    }

    /**
     * Remove the write permission of a file or directory. Skip the test if the permission does not stop JMRI. This
     * happens when the tests run as the user root, and on some file systems.
     */
    private static void makeReadOnly(Path path) {
        Assumptions.assumeTrue(path.toFile().setWritable(false), "The file system does not support this test");
        if (Files.isWritable(path)) {
            makeWritable(path);
            Assumptions.abort("The user can write a file that has no write permission");
        }
    }

    private static void makeWritable(Path path) {
        assertTrue(path.toFile().setWritable(true), "Restore the write permission of " + path);
    }

    @Test
    public void testIsAdminPasswordDefault(@TempDir Path preferencesDirectory) {
        System.setProperty("jmri.prefsdir", preferencesDirectory.toString());
        DefaultPermissionManager m = new DefaultPermissionManager().init();
        jmri.User admin = m.getUsers().stream().filter(u -> "admin".equals(u.getUserName())).findFirst().orElseThrow();
        // The permission system is off, so the method setPassword() does not check the permission.
        // The admin user is shared by all permission managers, so restore the default password at the end.
        try {
            admin.setPassword("jmri");
            assertTrue(m.isAdminPasswordDefault());
            admin.setPassword("another password");
            assertFalse(m.isAdminPasswordDefault());
        } finally {
            admin.setPassword("jmri");
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        manager = new DefaultPermissionManager().init();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
