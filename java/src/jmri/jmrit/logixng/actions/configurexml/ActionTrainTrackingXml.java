package jmri.jmrit.logixng.actions.configurexml;

import jmri.*;
import jmri.configurexml.JmriConfigureXmlException;
import jmri.jmrit.logixng.DigitalActionManager;
import jmri.jmrit.logixng.actions.ActionTrainTracking;
import jmri.jmrit.logixng.util.configurexml.*;

import org.jdom2.Element;

/**
 * Handle XML configuration for ActionTrainTracking objects.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class ActionTrainTrackingXml extends jmri.managers.configurexml.AbstractNamedBeanManagerConfigXML {

    public ActionTrainTrackingXml() {
    }

    /**
     * Default implementation for storing the contents of an ActionTrainTracking
     *
     * @param o Object to store, of type ActionTrainTracking
     * @return Element containing the complete info
     */
    @Override
    public Element store(Object o) {
        ActionTrainTracking p = (ActionTrainTracking) o;

        Element element = new Element("ActionTrainTracking");
        element.setAttribute("class", this.getClass().getName());
        element.addContent(new Element("systemName").addContent(p.getSystemName()));

        storeCommon(p, element);

        var selectNamedBeanXml = new LogixNG_SelectNamedBeanXml<Block>();
        var selectEnumXml = new LogixNG_SelectEnumXml<ActionTrainTracking.Operation>();
        var selectStringXml = new LogixNG_SelectStringXml();

        element.addContent(selectNamedBeanXml.store(p.getSelectNamedBean(), "namedBean"));
        element.addContent(selectEnumXml.store(p.getSelectEnum(), "operation"));
        element.addContent(selectStringXml.store(p.getSelectTrainName(), "trainName"));
        element.addContent(new LogixNG_SelectEnumXml<ActionTrainTracking.TrainEnd>().store(p.getSelectEnd(), "end"));

        return element;
    }

    @Override
    public boolean load(Element shared, Element perNode) throws JmriConfigureXmlException {
        String sys = getSystemName(shared);
        String uname = getUserName(shared);
        ActionTrainTracking h = new ActionTrainTracking(sys, uname);

        loadCommon(h, shared);

        var selectNamedBeanXml = new LogixNG_SelectNamedBeanXml<Block>();
        var selectEnumXml = new LogixNG_SelectEnumXml<ActionTrainTracking.Operation>();
        var selectStringXml = new LogixNG_SelectStringXml();

        selectNamedBeanXml.load(shared.getChild("namedBean"), h.getSelectNamedBean());
        selectEnumXml.load(shared.getChild("operation"), h.getSelectEnum());
        selectStringXml.load(shared.getChild("trainName"), h.getSelectTrainName());
        // not in a file stored before 5.19.4: the end is then the default
        new LogixNG_SelectEnumXml<ActionTrainTracking.TrainEnd>().load(shared.getChild("end"), h.getSelectEnd());

        InstanceManager.getDefault(DigitalActionManager.class).registerAction(h);
        return true;
    }
}
