package apps;

import jmri.InstanceManager;
import jmri.PermissionManager;
import jmri.jmrit.permission.DefaultPermissionManager;

/**
 * Startup arguments that turn the permission system on or off.
 * <p>
 * The argument {@value #ENABLE} turns the permission system on. The argument
 * {@value #DISABLE} turns it off. The case of the argument does not matter.
 * Each argument stores the setting, as the Permissions preferences do, and
 * then JMRI starts as usual. If both arguments are present, the setting does
 * not change.
 * <p>
 * Anybody who can start JMRI with an argument can also edit the permissions
 * settings file. These arguments give no new access.
 *
 * @author Alix ANNERAUD Copyright 2026
 */
final class PermissionArguments {

    static final String ENABLE = "/enable_permissions";
    static final String DISABLE = "/disable_permissions";

    private PermissionArguments() {
        // Utility class. Do not create an instance.
    }

    /**
     * Turn the permission system on or off, as the arguments say, and store the
     * setting. Do nothing if no permission argument is present. Log an error
     * and do not change the setting if both permission arguments are present.
     * <p>
     * The caller must call this method before the profile starts a server, so
     * the web server and the JSON server use the new setting from the first
     * request.
     *
     * @param arguments the arguments of the application, can be null
     */
    static void apply(String[] arguments) {
        boolean enable = false;
        boolean disable = false;
        if (arguments != null) {
            for (String argument : arguments) {
                enable |= isEnable(argument);
                disable |= isDisable(argument);
            }
        }
        if (enable && disable) {
            log.error("The arguments {} and {} are both present. The setting of the permission system does not change.",
                    ENABLE, DISABLE);
            return;
        }
        if (!enable && !disable) {
            return;
        }
        PermissionManager manager = InstanceManager.getDefault(PermissionManager.class);
        if (!(manager instanceof DefaultPermissionManager)) {
            log.error("The permission manager {} does not support the argument {}.",
                    manager.getClass().getName(), enable ? ENABLE : DISABLE);
            return;
        }
        DefaultPermissionManager defaultManager = (DefaultPermissionManager) manager;
        boolean changes = defaultManager.isEnabled() != enable;
        if (!defaultManager.setEnabledAndStore(enable)) {
            return; // The permission manager logged the reason
        }
        String state = enable ? "enabled" : "disabled";
        if (changes) {
            log.info("Permission system is {}. The setting is stored.", state);
        } else {
            log.info("Permission system is {} already. The settings file does not change.", state);
        }
        if (enable && defaultManager.isAdminPasswordDefault()) {
            log.warn("The administrator user has the default password. Anybody who knows it has full access."
                    + " Change the password in the Permissions preferences.");
        }
    }

    /**
     * Test if an argument is one of the permission arguments.
     *
     * @param argument the argument, can be null
     * @return true if the argument is {@value #ENABLE} or {@value #DISABLE}
     *         in any case, false otherwise
     */
    static boolean isPermissionArgument(String argument) {
        return isEnable(argument) || isDisable(argument);
    }

    private static boolean isEnable(String argument) {
        return ENABLE.equalsIgnoreCase(argument);
    }

    private static boolean isDisable(String argument) {
        return DISABLE.equalsIgnoreCase(argument);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PermissionArguments.class);

}
