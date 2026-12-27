package jmri.time.implementation.configurexml;

import java.util.Objects;

import jmri.InstanceManager;
import jmri.configurexml.JmriConfigureXmlException;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.SelectTimeProvider;

import org.jdom2.Element;

/**
 * Store and load a SelectTimeProvider.
 */
public class SelectTimeProviderXml extends AbstractTimeConsumerXml {

    @Override
    public Element store(Object o) {
        SelectTimeProvider p = (SelectTimeProvider) o;

        Element element = new Element("SelectTimeProvider");
        element.setAttribute("class", this.getClass().getName());
        element.addContent(new Element("systemName").addContent(p.getSystemName()));

        storeCommon(p, element);

        element.addContent(new Element("follows").addContent(p.getFollowedTimeProvider().getSystemName()));

        return element;
    }

    @Override
    public boolean load(Element shared, Element perNode) throws JmriConfigureXmlException {
        String sys = getSystemName(shared);
        String uname = getUserName(shared);

        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getBySystemName(sys);

        if (tp == null) {
            tp = new SelectTimeProvider(sys, getInternalTimeProvider()).init();
            InstanceManager.getDefault(TimeProviderManager.class).register(tp);
        }

        if (!Objects.equals(uname, tp.getUserName())) {
            tp.setUserName(uname);
        }

        loadCommon(tp, shared);

        return true;
    }

    /** {@inheritDoc} */
    @Override
    public void loadLinks(Element shared) {
        String sys = getSystemName(shared);
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getBySystemName(sys);
        // without a name it follows the main time provider
        boolean hasName = shared.getChild("follows") != null;
        TimeProvider followed = hasName ? findTimeProvider(shared, "follows") : null;
        if (!(tp instanceof SelectTimeProvider) || (hasName && followed == null)) {
            return;
        }
        try {
            ((SelectTimeProvider) tp).setFollowedTimeProvider(followed);
        } catch (IllegalArgumentException ex) {
            log.error("Cannot load what {} follows", sys, ex);
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SelectTimeProviderXml.class);

}
