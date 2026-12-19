package jmri.jmrit.trainrecord.swing;

import java.util.Locale;

import jmri.util.startup.AbstractStartupActionFactory;
import jmri.util.startup.StartupActionFactory;

import org.openide.util.lookup.ServiceProvider;

/**
 * Train tracking's Start Up action: open the Train Positions window, which
 * also restores the trains kept from the last session.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = StartupActionFactory.class)
public final class TrainTrackingStartupActionFactory extends AbstractStartupActionFactory {

    @Override
    public String getTitle(Class<?> clazz, Locale locale) throws IllegalArgumentException {
        if (clazz.equals(TrainPositionsFrame.Action.class)) {
            return Bundle.getMessage(locale, "StartupTrainPositionsAction");
        }
        throw new IllegalArgumentException(clazz.getName() + " is not supported by " + this.getClass().getName());
    }

    @Override
    public Class<?>[] getActionClasses() {
        return new Class<?>[]{TrainPositionsFrame.Action.class};
    }
}
