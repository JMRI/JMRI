package apps;

/**
 * Startup arguments that turn the permission system on or off.
 * <p>
 * The argument {@value #ENABLE} turns the permission system on. The argument
 * {@value #DISABLE} turns it off. The case of the argument does not matter.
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

}
