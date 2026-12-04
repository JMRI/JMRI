package jmri.jmrit.logixng.expressions.configurexml;

import jmri.*;
import jmri.configurexml.JmriConfigureXmlException;
import jmri.jmrit.logixng.*;
import jmri.jmrit.logixng.expressions.ExpressionTrainTracking;
import jmri.jmrit.logixng.util.configurexml.LogixNG_SelectNamedBeanXml;
import jmri.jmrit.logixng.util.configurexml.LogixNG_SelectEnumXml;
import jmri.jmrit.logixng.util.configurexml.LogixNG_SelectStringXml;

import org.jdom2.Element;

/**
 * Handle XML configuration for ExpressionTrainTracking objects.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class ExpressionTrainTrackingXml extends jmri.managers.configurexml.AbstractNamedBeanManagerConfigXML {

    public ExpressionTrainTrackingXml() {
    }

    /**
     * Default implementation for storing the contents of a ExpressionTrainTracking
     *
     * @param o Object to store, of type ExpressionTrainTracking
     * @return Element containing the complete info
     */
    @Override
    public Element store(Object o) {
        ExpressionTrainTracking p = (ExpressionTrainTracking) o;

        Element element = new Element("ExpressionTrainTracking");
        element.setAttribute("class", this.getClass().getName());
        element.addContent(new Element("systemName").addContent(p.getSystemName()));

        storeCommon(p, element);

        var selectNamedBeanXml = new LogixNG_SelectNamedBeanXml<Block>();
        var selectEnumXml = new LogixNG_SelectEnumXml<ExpressionTrainTracking.TrainTrackingState>();
        var selectStringXml = new LogixNG_SelectStringXml();

        element.addContent(selectNamedBeanXml.store(p.getSelectNamedBean(), "namedBean"));
        element.addContent(new Element("is_isNot").addContent(p.get_Is_IsNot().name()));
        element.addContent(selectEnumXml.store(p.getSelectEnum(), "stateData"));
        element.addContent(selectStringXml.store(p.getSelectTrainName(), "trainNameData"));

        return element;
    }

    @Override
    public boolean load(Element shared, Element perNode) throws JmriConfigureXmlException {
        String sys = getSystemName(shared);
        String uname = getUserName(shared);
        ExpressionTrainTracking h = new ExpressionTrainTracking(sys, uname);

        loadCommon(h, shared);

        var selectNamedBeanXml = new LogixNG_SelectNamedBeanXml<Block>();
        var selectEnumXml = new LogixNG_SelectEnumXml<ExpressionTrainTracking.TrainTrackingState>();
        var selectStringXml = new LogixNG_SelectStringXml();

        selectNamedBeanXml.load(shared.getChild("namedBean"), h.getSelectNamedBean());

        Element is_IsNot = shared.getChild("is_isNot");
        if (is_IsNot != null) {
            h.set_Is_IsNot(Is_IsNot_Enum.valueOf(is_IsNot.getTextTrim()));
        }

        selectEnumXml.load(shared.getChild("stateData"), h.getSelectEnum());
        selectStringXml.load(shared.getChild("trainNameData"), h.getSelectTrainName());

        InstanceManager.getDefault(DigitalExpressionManager.class).registerExpression(h);
        return true;
    }
}
