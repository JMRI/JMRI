package jmri.jmrit.throttle.actions;

import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.ActionMap;

import jmri.InstanceManager;
import jmri.jmrit.throttle.ThrottleFrameManager;
import jmri.jmrit.throttle.interfaces.ThrottleControllersUIContainer;

/**
 * The actions applicable to a ThrottleControllersUIContainer (ThrottleWindow or SimpleThrottleWindow)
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

public class ThrottleControllersUIContainerActions {
    
    protected final ThrottleControllersUIContainer tcuic;
    protected ActionMap myActionMap;
    
    public ThrottleControllersUIContainerActions(ThrottleControllersUIContainer tc) {
        tcuic = tc;
        buildActionMap();
    }

    public ActionMap getActionMap() {
        return myActionMap;
    }

    protected void buildActionMap() {
        myActionMap = new ActionMap();
                     
        // Throttle windows control
        myActionMap.put("nextThrottleWindow", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                InstanceManager.getDefault(ThrottleFrameManager.class).requestFocusForNextThrottleWindow();
            }            
        });
        myActionMap.put("previousThrottleWindow", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                InstanceManager.getDefault(ThrottleFrameManager.class).requestFocusForPreviousThrottleWindow();
            }            
        });
    }     
}
