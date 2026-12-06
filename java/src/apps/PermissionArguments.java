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
 * Only {@link apps.JmriFaceless} accepts these arguments. Every other
 * application ignores them, logs a warning and does not change the setting.
 * <p>
 * The arguments cannot change a settings file that JMRI cannot write. An
 * administrator can set the permission system, then make the file read-only
 * for the user that runs JMRI. See
 * {@link DefaultPermissionManager#setEnabledAndStore(boolean)}.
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
     * request. Only {@link apps.JmriFaceless} calls this method. Other
     * applications call {@link #warnIgnored(String[])}.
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
     * Get the first argument that is not a permission argument. The
     * application can use this argument as the configuration file name. The
     * permission arguments can be in any position before it.
     *
     * @param arguments the arguments of the application
     * @return the first argument that is not a permission argument, or null
     *         if there is none
     */
    static String firstNonPermissionArgument(String[] arguments) {
        for (String argument : arguments) {
            if (!isPermissionArgument(argument)) {
                return argument;
            }
        }
        return null;
    }

    /**
     * Log a warning for each permission argument. Call this method from an
     * application that does not accept the arguments. Every application
     * except {@link apps.JmriFaceless} does not accept them.
     *
     * @param arguments the arguments of the application
     */
    static void warnIgnored(String[] arguments) {
        for (String argument : arguments) {
            if (isPermissionArgument(argument)) {
                log.warn("This application does not accept the argument {}. The permission system does not change."
                        + " Use the Permissions preferences to turn it on or off.", argument);
            }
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
