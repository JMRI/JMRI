package jmri.time.implementation.configurexml;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.managers.configurexml.AbstractNamedBeanManagerConfigXML;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;

import org.jdom2.Element;

/**
 * Abstract class to store and load a time provider that follows other time
 * providers. The other ones can be later in the file, so the manager loads all
 * time providers first, and then calls {@link #loadLinks(Element)}.
 */
public abstract class AbstractTimeConsumerXml extends AbstractNamedBeanManagerConfigXML {

    /**
     * Load which time providers this time provider follows.
     * @param shared the element of this time provider
     */
    public abstract void loadLinks(@Nonnull Element shared);

    /**
     * Find the time provider that a child element names.
     * It logs an error if there is no time provider with that name.
     * @param shared    the element of this time provider
     * @param childName the name of the child element
     * @return the time provider, or null if there is no such time provider
     */
    @CheckForNull
    protected static TimeProvider findTimeProvider(@Nonnull Element shared, @Nonnull String childName) {
        String name = shared.getChildTextTrim(childName);
        TimeProvider tp = name == null ? null
                : InstanceManager.getDefault(TimeProviderManager.class).getBySystemName(name);
        if (tp == null) {
            log.error("No time provider {} for {} to follow", name, shared.getChildTextTrim("systemName"));
        }
        return tp;
    }

    /**
     * Get the time provider that a new time provider follows until its links are loaded.
     * @return the internal time provider
     */
    @Nonnull
    protected static TimeProvider getInternalTimeProvider() {
        TimeProviderManager manager = InstanceManager.getDefault(TimeProviderManager.class);
        TimeProvider tp = manager.getBySystemName(manager.makeSystemName(InternalTimeProvider.DEFAULT_NAME));
        if (tp == null) {
            throw new IllegalStateException("There is no internal time provider");
        }
        return tp;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AbstractTimeConsumerXml.class);

}
