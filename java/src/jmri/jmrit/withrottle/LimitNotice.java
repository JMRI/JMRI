package jmri.jmrit.withrottle;

import java.beans.PropertyChangeListener;
import java.util.function.Consumer;

import javax.annotation.Nonnull;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.jmrix.AbstractThrottle;
import jmri.jmrix.ThrottleSpeedLimits;

/**
 * Tells the user of a WiThrottle device why JMRI holds a loco back, as
 * nothing else on the device shows it: once as it is slowed, and once as it is
 * held at stop, for each reason. The speed isn't given, as it can change many
 * times as a train comes up to its stop.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
class LimitNotice {

    private final DccThrottle throttle;
    private final Consumer<String> device;
    private final PropertyChangeListener listener = e -> {
        if (isThisLoco(e.getNewValue())) {
            update();
        }
    };
    private String told = null;

    /**
     * @param throttle the loco's throttle
     * @param device   sends a message to the device
     */
    LimitNotice(@Nonnull DccThrottle throttle, @Nonnull Consumer<String> device) {
        this.throttle = throttle;
        this.device = device;
        InstanceManager.getDefault(ThrottleSpeedLimits.class)
                .addPropertyChangeListener(ThrottleSpeedLimits.PROPERTY_LIMIT, listener);
    }

    private boolean isThisLoco(Object address) {
        return throttle.getLocoAddress().equals(address);
    }

    /**
     * The limit, or the speed or direction asked for, may have changed: tell
     * the user if the loco is held back now and it hasn't been told.
     */
    final synchronized void update() {
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        boolean forward = throttle.getIsForward();
        float limit = limits.getSpeedLimit(throttle.getLocoAddress(), forward);
        String reason = limits.getReason(throttle.getLocoAddress(), forward);
        if (Float.isNaN(limit) || reason == null) {
            told = null;
            return;
        }
        // the throttle's own speed setting is as limited
        float asked = throttle instanceof AbstractThrottle ? ((AbstractThrottle) throttle).getRequestedSpeed()
                : throttle.getSpeedSetting();
        if (!(asked > limit)) {
            return; // it runs at the speed asked for
        }
        String message = Bundle.getMessage(limit > 0.0f ? "InfoSpeedLimitSlowed" : "InfoSpeedLimitStop",
                String.valueOf(throttle.getLocoAddress().getNumber()), reason); // not "1,234"
        if (!message.equals(told)) {
            told = message;
            device.accept(message);
        }
    }

    void dispose() {
        InstanceManager.getDefault(ThrottleSpeedLimits.class)
                .removePropertyChangeListener(ThrottleSpeedLimits.PROPERTY_LIMIT, listener);
    }

}
