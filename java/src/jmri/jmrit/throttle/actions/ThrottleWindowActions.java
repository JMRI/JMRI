package jmri.jmrit.throttle.actions;

import java.awt.event.ActionEvent;

import javax.swing.AbstractAction;

import jmri.jmrit.throttle.ThrottleWindow;

/**
 * The actions applicable to a ThrottleWindow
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

public class ThrottleWindowActions extends ThrottleControllersUIContainerActions {
        
    public ThrottleWindowActions(ThrottleWindow tw) {
        super(tw);
    }

    @Override
    protected void buildActionMap() {
        super.buildActionMap();
                
        // Throttle frames control
        myActionMap.put("nextThrottleFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).nextThrottleFrame();
            }            
        });
        myActionMap.put("previousThrottleFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).previousThrottleFrame();
            }            
        }); 
        myActionMap.put("nextRunningThrottleFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).nextRunningThrottleFrame();
            }            
        });
        myActionMap.put("previousRunningThrottleFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).previousRunningThrottleFrame();
            }            
        });
        myActionMap.put("nextThrottleFrameWithActiveFunction", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).nextThrottleFrameWithActiveFunction();
            }            
        });
        myActionMap.put("previousThrottleFrameWithActiveFunction", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).previousThrottleFrameWithActiveFunction();
            }            
        });        
        // throttle controller creation / deletion
        myActionMap.put("newThrottleController", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).newThrottleController();
            }            
        });
        myActionMap.put("closeCurrentThrottleController", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).closeCurentThrottleController();
            }            
        });
        // load/save throttle controller
        myActionMap.put("loadThrottleController", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).getCurentThrottleController().loadThrottleFile(null);
            }            
        });
        myActionMap.put("saveThrottleController", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).getCurentThrottleController().saveThrottle();
            }            
        });
        myActionMap.put("saveThrottleControllerAs", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).getCurentThrottleController().saveThrottleAs();
            }            
        });
        // switch edit / play mode
        myActionMap.put("switchEditMode", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).setEditMode(!((ThrottleWindow) tcuic).isEditMode());
            }            
        });
        // reset function panel buttons
        myActionMap.put("resetFunctionPanelButtons", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).getCurentThrottleController().resetFunctionPanelButton();
            }            
        });
        // get all inner components in bounds of the throttle window
        myActionMap.put("getAllInnerComponentsInBounds", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                ((ThrottleWindow) tcuic).getCurentThrottleController().makeAllComponentsInBounds();
            }            
        });        

    }     
}
