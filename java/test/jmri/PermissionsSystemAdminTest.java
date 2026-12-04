package jmri;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import jmri.BooleanPermission.BooleanValue;
import jmri.swing.PermissionSwingTools;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

/**
 * Tests for the remote permissions of {@link PermissionsSystemAdmin}.
 */
public class PermissionsSystemAdminTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void testRemotePermissions(boolean restart) {
        BooleanPermission permission = (BooleanPermission) (restart
                ? PermissionsSystemAdmin.PERMISSION_REMOTE_RESTART
                : PermissionsSystemAdmin.PERMISSION_REMOTE_CONFIGURATION);
        Role admin = Mockito.mock(Role.class);
        Mockito.when(admin.isAdminRole()).thenReturn(true);
        Role user = Mockito.mock(Role.class);
        Mockito.when(user.isStandardUserRole()).thenReturn(true);
        Role guest = Mockito.mock(Role.class);

        assertEquals(BooleanValue.TRUE, permission.getDefaultPermission(admin));
        assertEquals(BooleanValue.FALSE, permission.getDefaultPermission(user));
        assertEquals(BooleanValue.FALSE, permission.getDefaultPermission(guest));
        assertEquals(PermissionsSystemAdmin.PERMISSION_OWNER_SYSTEM_ADMIN, permission.getOwner());
        // Preferences > Permissions can show it
        assertNotNull(PermissionSwingTools.getPermissionSwingForClass(permission));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
