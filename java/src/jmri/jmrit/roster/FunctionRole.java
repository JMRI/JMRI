package jmri.jmrit.roster;

/**
 * What a decoder function does to how a locomotive moves or is run, as given
 * in its roster entry. Tools that run a locomotive read the roles, rather than
 * guessing from function numbers or labels, which differ from decoder to
 * decoder.
 * <p>
 * A function can have more than one role, where the decoder does both on one
 * key. Only one function has the {@link #SHUNTING} role: the roster entry's
 * shunting function, which the throttle's shunting switch uses.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public enum FunctionRole {

    /** Turns the decoder's acceleration and braking momentum off. */
    MOMENTUM_OFF("FunctionRoleMomentumOff"),
    /** Brakes the locomotive. */
    BRAKE("FunctionRoleBrake"),
    /** Holds the locomotive's speed while the sound changes, as for coasting. */
    DRIVE_HOLD("FunctionRoleDriveHold"),
    /** Shunting mode, often half speed: the roster entry's shunting function. */
    SHUNTING("FunctionRoleShunting"),
    /** Simulates a heavy train, as with extra momentum. */
    LOAD("FunctionRoleLoad"),
    /** Turns the sound on. */
    SOUND_ON("FunctionRoleSoundOn");

    private final String bundleKey;

    FunctionRole(String bundleKey) {
        this.bundleKey = bundleKey;
    }

    /**
     * {@inheritDoc}
     *
     * @return the role's name in the user's language
     */
    @Override
    public String toString() {
        return Bundle.getMessage(bundleKey);
    }
}
