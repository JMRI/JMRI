package jmri;


import org.openide.util.lookup.ServiceProvider;

/**
 * Standard permissions.
 *
 * @author Daniel Bergqvist (C) 2024
 */
public class PermissionsSystemAdmin {

    public static final PermissionOwner PERMISSION_OWNER_SYSTEM_ADMIN =
            new PermissionOwnerSystemAdmin();

    public static final Permission PERMISSION_EDIT_PREFERENCES =
            new PermissionEditPreferences();

    public static final Permission PERMISSION_EDIT_PERMISSIONS =
            new PermissionEditPermissions();

    public static final Permission PERMISSION_EDIT_OWN_PASSWORD =
            new PermissionEditOwnPassword();

    /**
     * Permission for a remote client, for example a JSON client, to configure
     * connections and to restart JMRI.
     *
     * @since 5.19.2
     */
    public static final Permission PERMISSION_REMOTE_CONFIGURATION =
            new PermissionRemoteConfiguration();


    @ServiceProvider(service = PermissionFactory.class)
    public static class Factory implements PermissionFactory {

        @Override
        public void register(PermissionManager manager) {
            manager.registerOwner(PERMISSION_OWNER_SYSTEM_ADMIN);
            manager.registerPermission(PERMISSION_EDIT_PREFERENCES);
            manager.registerPermission(PERMISSION_EDIT_PERMISSIONS);
            manager.registerPermission(PERMISSION_EDIT_OWN_PASSWORD);
            manager.registerPermission(PERMISSION_REMOTE_CONFIGURATION);
        }

    }


    public static class PermissionOwnerSystemAdmin implements PermissionOwner {

        @Override
        public String getName() {
            return Bundle.getMessage("PermissionsSystemAdmin_PermissionOwnerSystemAdmin");
        }

    }

    public static class PermissionEditPermissions implements BooleanPermission {

        @Override
        public PermissionOwner getOwner() {
            return PERMISSION_OWNER_SYSTEM_ADMIN;
        }

        @Override
        public String getName() {
            return Bundle.getMessage("PermissionsSystemAdmin_PermissionEditPermissions");
        }

        @Override
        public BooleanValue getDefaultPermission(Role role) {
            return BooleanValue.get(role.isAdminRole());
        }

    }

    public static class PermissionEditPreferences implements BooleanPermission {

        @Override
        public PermissionOwner getOwner() {
            return PERMISSION_OWNER_SYSTEM_ADMIN;
        }

        @Override
        public String getName() {
            return Bundle.getMessage("PermissionsSystemAdmin_PermissionEditPreferences");
        }

        @Override
        public BooleanValue getDefaultPermission(Role role) {
            return BooleanValue.get(role.isAdminRole());
        }

    }

    public static class PermissionEditOwnPassword implements BooleanPermission {

        @Override
        public PermissionOwner getOwner() {
            return PERMISSION_OWNER_SYSTEM_ADMIN;
        }

        @Override
        public String getName() {
            return Bundle.getMessage("PermissionsSystemAdmin_PermissionChangeOwnPassword");
        }

        @Override
        public BooleanValue getDefaultPermission(Role role) {
            return BooleanValue.get(role.isAdminRole() || role.isStandardUserRole());
        }

    }

    /**
     * Configure connections and restart JMRI from a remote client. This
     * permission is denied to all roles by default, because a remote client
     * can then change the hardware connections of the layout.
     */
    public static class PermissionRemoteConfiguration implements BooleanPermission {

        @Override
        public PermissionOwner getOwner() {
            return PERMISSION_OWNER_SYSTEM_ADMIN;
        }

        @Override
        public String getName() {
            return Bundle.getMessage("PermissionsSystemAdmin_PermissionRemoteConfiguration");
        }

        @Override
        public BooleanValue getDefaultPermission(Role role) {
            return BooleanValue.FALSE;
        }

    }

    // This class should never be instantiated.
    private PermissionsSystemAdmin() {}


}
