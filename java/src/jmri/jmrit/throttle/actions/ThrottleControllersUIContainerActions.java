package jmri.jmrit.throttle.actions;

import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.ActionMap;

import jmri.InstanceManager;
import jmri.jmrit.throttle.ThrottleFrameManager;
import jmri.jmrit.throttle.ThrottleWindow;
import jmri.jmrit.throttle.interfaces.ThrottleControllersUIContainer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
    private final List<String> actionStrings = new ArrayList<>(Arrays.asList( 
        "nextThrottleFrame", "previousThrottleFrame", "nextRunningThrottleFrame", "previousRunningThrottleFrame",
        "nextThrottleWindow", "previousThrottleWindow", "newThrottleController", "closeCurrentThrottleController",
        "loadThrottleController", "saveThrottleController", "saveThrottleControllerAs"
    ) );
    private ActionMap myActionMap;
    
    public ThrottleControllersUIContainerActions(ThrottleControllersUIContainer tw) {
        tcuic = tw;
        buildActionMap();
    }

    public ActionMap getActionMap() {
        return myActionMap;
    }

    public List<String> getActionStrings() {
        return actionStrings;
    }

    private void buildActionMap() {
        myActionMap = new ActionMap();
                
        // Throttle frames control
        myActionMap.put("nextThrottleFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (tcuic instanceof ThrottleWindow) {
                    ((ThrottleWindow)tcuic).nextThrottleFrame();
                }
            }            
        });
        myActionMap.put("previousThrottleFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (tcuic instanceof ThrottleWindow) {
                    ((ThrottleWindow)tcuic).previousThrottleFrame();
                }
            }            
        }); 
        myActionMap.put("nextRunningThrottleFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (tcuic instanceof ThrottleWindow) {
                    ((ThrottleWindow)tcuic).nextRunningThrottleFrame();
                }
            }            
        });
        myActionMap.put("previousRunningThrottleFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (tcuic instanceof ThrottleWindow) {
                    ((ThrottleWindow)tcuic).previousRunningThrottleFrame();
                }
            }            
        });        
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
        
//    private static final Logger log = LoggerFactory.getLogger(ThrottleControllersUIContainerActions.class);    
}
