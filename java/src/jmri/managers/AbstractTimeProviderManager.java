package jmri.managers;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyVetoException;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.*;
import jmri.time.TimeConsumer;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;

/**
 * Abstract implementation of time provider manager.
 *
 * @author Daniel Bergqvist (C) 2025
 */
public abstract class AbstractTimeProviderManager extends AbstractManager<TimeProvider>
        implements TimeProviderManager {

    public AbstractTimeProviderManager(SystemConnectionMemo memo) {
        super(memo);
    }

    /** {@inheritDoc} */
    @Override
    public final char typeLetter() {
        return 'U';
    }

    /** {@inheritDoc} */
    @Override
    public final Class<TimeProvider> getNamedBeanClass() {
        return TimeProvider.class;
    }

    /** {@inheritDoc} */
    @Override
    public final int getXMLOrder() {
        return Manager.TIMEPROVIDERS;
    }

    /** {@inheritDoc} */
    @Override
    public final String getBeanTypeHandled(boolean plural) {
        return Bundle.getMessage(plural ? "BeanNameTimeProviders" : "BeanNameTimeProvider");
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public TimeProvider getTimeProvider() {
        return InstanceManager.getDefault(TimeProviderManager.class).getTimeProvider();
    }

    /**
     * {@inheritDoc}
     * A time provider that another one follows, or can change to, can't be deleted.
     */
    @Override
    public void deleteBean(@Nonnull TimeProvider bean, @Nonnull String property) throws PropertyVetoException {
        TimeProvider consumer = findConsumer(bean);
        if (consumer != null) {
            throw new PropertyVetoException(getIsFollowedMessage(bean, consumer),
                    new PropertyChangeEvent(this, PROPERTY_DO_NOT_DELETE, bean, null));
        }
        super.deleteBean(bean, property);
    }

    /**
     * {@inheritDoc}
     * A time provider that another one follows, or can change to, can't be deregistered.
     * @throws IllegalArgumentException if another time provider follows the bean or can change to it
     */
    @Override
    public void deregister(@Nonnull TimeProvider bean) {
        TimeProvider consumer = findConsumer(bean);
        if (consumer != null) {
            throw new IllegalArgumentException(getIsFollowedMessage(bean, consumer));
        }
        super.deregister(bean);
    }

    // the consumer can be on another connection, so look in the default manager
    @CheckForNull
    private static TimeProvider findConsumer(TimeProvider bean) {
        for (TimeProvider tp : InstanceManager.getDefault(TimeProviderManager.class).getNamedBeanSet()) {
            if (tp instanceof TimeConsumer && ((TimeConsumer) tp).getSelectableTimeProviders().contains(bean)) {
                return tp;
            }
        }
        return null;
    }

    private static String getIsFollowedMessage(TimeProvider bean, TimeProvider consumer) {
        return Bundle.getMessage("TimeProviderIsFollowed", bean.getDisplayName(), consumer.getDisplayName());
    }

    @Override
    public void dispose() {
        for (var tp : getNamedBeanSet()) {
            tp.dispose();
        }
        super.dispose();
    }

}
