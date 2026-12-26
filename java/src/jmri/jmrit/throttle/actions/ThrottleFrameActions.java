package jmri.jmrit.throttle.actions;

import java.awt.event.ActionEvent;
import java.beans.PropertyVetoException;

import javax.swing.AbstractAction;
import javax.swing.JInternalFrame;

import jmri.jmrit.throttle.implementation.ThrottleFrame;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The actions applicable to a ThrottleFrame 
 * 
 * <hr>
 * This file is part of JMRI.
 * <p>
 * JMRI is free software; you can redistribute it and/or modify it under the
 * terms of version 2 of the GNU General Public License as published by the Free
 * Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @author Lionel Jeanson
 * 
 */

public class ThrottleFrameActions extends ThrottleControllerUIActions {

    
    public ThrottleFrameActions(ThrottleFrame tf) {
        super(tf);    
    }

    @Override
    protected void buildActionMap() {
        super.buildActionMap();
        
        // Throttle window cycling
        myActionMap.put("nextJInternalFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleFrame)tf).activateNextJInternalFrame();
            }            
        });
        myActionMap.put("previousJInternalFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleFrame)tf).activatePreviousJInternalFrame();
            }            
        });
        myActionMap.put("showControlPanel", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                toFront(((ThrottleFrame)tf).getControlPanelJIF());
            }            
        });
        myActionMap.put("showFunctionPanel", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                toFront(((ThrottleFrame)tf).getFunctionPanelJIF());
            }            
        });
        myActionMap.put("showAddressPanel", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                toFront(((ThrottleFrame)tf).getAddressPanelJIF());
            }            
        });        
    }

    private void toFront(JInternalFrame jif) {
        if (jif == null) {
            return;
        }
        if (!jif.isVisible()) {
            jif.setVisible(true);
        }        
        if (jif.isIcon()) {
            try {
                jif.setIcon(false);
            } catch (PropertyVetoException ex) {
                log.debug("JInternalFrame uniconify, vetoed");
            }
        }
        jif.requestFocus();
        jif.toFront();
        try {
            jif.setSelected(true);
        } catch (java.beans.PropertyVetoException ex) {
            log.debug("JInternalFrame selection, vetoed");
        }
    }

    private static final Logger log = LoggerFactory.getLogger(ThrottleFrameActions.class);    

}
