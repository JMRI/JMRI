package jmri.jmrit.permission;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for DefaultUser.
 *
 * @author Keith Bruce (C) 2026
 */
public class DefaultUserTest {

    @Test
    public void testCheckPassword() {
        DefaultUser user = new DefaultUser("testuser", "testpass");

        assertTrue(user.checkPassword("testpass"), "The right password is accepted");
        assertFalse(user.checkPassword("wrongpass"), "A wrong password is refused");
        assertFalse(user.checkPassword("testpas"), "The start of the password is refused");
        assertFalse(user.checkPassword("testpass "), "The password with a space after it is refused");
        assertFalse(user.checkPassword("Testpass"), "The password in another case is refused");
        assertFalse(user.checkPassword(""), "An empty password is refused");
    }

    /**
     * A user read from the settings file has the stored hash and seed, not the password.
     */
    @Test
    public void testCheckPasswordOfStoredUser() {
        DefaultUser user = new DefaultUser("testuser", "testpass");
        DefaultUser stored = new DefaultUser("testuser", user.getPassword(), user.getSeed());

        assertTrue(stored.checkPassword("testpass"), "The right password is accepted");
        assertFalse(stored.checkPassword("wrongpass"), "A wrong password is refused");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
