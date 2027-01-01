package jmri.time.implementation.configurexml;

import java.util.function.Consumer;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.managers.configurexml.AbstractNamedBeanManagerConfigXML;
import jmri.time.JmriTimeProviderLoopException;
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
     * @return false if a link was refused because there would be a loop, true otherwise
     */
    public abstract boolean loadLinks(@Nonnull Element shared);

    /**
     * Find the time provider that a child element names.
     * It logs an error if there is no time provider with that name.
     * @param shared    the element of this time provider
     * @param childName the name of the child element
     * @return the time provider, or null if there is no such time provider
     */
    @CheckForNull
    private static TimeProvider findTimeProvider(@Nonnull Element shared, @Nonnull String childName) {
        String name = shared.getChildTextTrim(childName);
        TimeProvider tp = name == null ? null
                : InstanceManager.getDefault(TimeProviderManager.class).getBySystemName(name);
        if (tp == null) {
            log.error("No time provider {} for {} to follow", name, shared.getChildTextTrim("systemName"));
        }
        return tp;
    }

    /**
     * Load one link. Without the child element, the link is the main time provider.
     * If there is no time provider with that name, it logs an error and the link
     * does not change.
     * @param shared    the element of this time provider
     * @param childName the name of the child element
     * @param setter    sets the link
     * @return false if the link was refused because there would be a loop, true otherwise
     */
    protected static boolean loadLink(@Nonnull Element shared, @Nonnull String childName,
            @Nonnull Consumer<TimeProvider> setter) {
        TimeProvider tp = null;
        if (shared.getChild(childName) != null) {
            tp = findTimeProvider(shared, childName);
            if (tp == null) {
                return true;
            }
        }
        try {
            setter.accept(tp);
            return true;
        } catch (JmriTimeProviderLoopException ex) {
            log.debug("Link refused", ex);
            return false;
        }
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
