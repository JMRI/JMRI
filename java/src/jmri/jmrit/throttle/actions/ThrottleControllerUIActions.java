package jmri.jmrit.throttle.actions;

import java.awt.event.ActionEvent;
import java.beans.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.ActionMap;
import javax.swing.JInternalFrame;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.jmrit.throttle.implementation.ThrottleFrame;
import jmri.jmrit.throttle.interfaces.ThrottleControllerUI;
import jmri.jmrit.throttle.preferences.ThrottlesPreferences;
import jmri.jmrit.throttle.preferences.ThrottlesPreferencesWindowKeyboardControls;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The actions applicable to a ThrottleControllerUI (ThrottleFrame or SimpleThrottlePanel)
 * This is the place where all actions on a Throttle are defined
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

public class ThrottleControllerUIActions implements PropertyChangeListener {
    
    protected final ThrottleControllerUI tf;
    protected ThrottlesPreferencesWindowKeyboardControls tpwkc;

    private final List<String> actionStrings = new ArrayList<>(Arrays.asList(       
        "nextJInternalFrame", "previousJInternalFrame", "showControlPanel", "showFunctionPanel", "showAddressPanel",
        "accelerate", "decelerate", "accelerateMore", "decelerateMore", "idle", "stop",
        "forward", "reverse", "switchDirection"
    ) );

    private ActionMap myActionMap;
    
    public ThrottleControllerUIActions(ThrottleControllerUI tf) {
        this.tf = tf;        
        resetTpwkc();
        completeActionStrings();
        buildActionMap();
    }

    public ActionMap getActionMap() {
        return myActionMap;
    }

    public List<String> getActionStrings() {
        return actionStrings;
    }

    private void completeActionStrings() {
        for (int i=0; i < tpwkc.getNbFunctionsKeys(); i++) {
            actionStrings.add("fn_"+i+"_Pressed");
            actionStrings.add("fn_"+i+"_Released");
        }
    }

    private void buildActionMap() {
        myActionMap = new ActionMap();
        // Throttle commands
        myActionMap.put("accelerate", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DccThrottle throttle = tf.getThrottle();
                if (throttle!=null) incrementSpeed(throttle, throttle.getSpeedIncrement());
            }            
        });
        myActionMap.put("decelerate", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DccThrottle throttle = tf.getThrottle();
                if (throttle!=null) incrementSpeed(throttle, -throttle.getSpeedIncrement());
            }            
        });
        myActionMap.put("accelerateMore", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DccThrottle throttle = tf.getThrottle();
                if (throttle!=null) incrementSpeed(throttle, throttle.getSpeedIncrement()*tpwkc.getMoreSpeedMultiplier());
            }            
        });
        myActionMap.put("decelerateMore", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DccThrottle throttle = tf.getThrottle();
                if (throttle!=null) incrementSpeed(throttle, -throttle.getSpeedIncrement()*tpwkc.getMoreSpeedMultiplier());
            }            
        });        
        myActionMap.put("idle", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DccThrottle throttle = tf.getThrottle();
                if (throttle!=null) throttle.setSpeedSetting(0);
            }            
        });
        myActionMap.put("stop", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DccThrottle throttle = tf.getThrottle();
                if (throttle!=null) throttle.setSpeedSetting(-1);
            }            
        });
        myActionMap.put("forward", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DccThrottle throttle = tf.getThrottle();
                if (throttle!=null) throttle.setIsForward(true);
            }            
        });
        myActionMap.put("reverse", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DccThrottle throttle = tf.getThrottle();
                if (throttle!=null) throttle.setIsForward(false);
            }            
        });
        myActionMap.put("switchDirection", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DccThrottle throttle = tf.getThrottle();
                if (throttle!=null) throttle.setIsForward(!throttle.getIsForward());
            }            
        });         
        
        // function buttons
        for (int i=0; i < tpwkc.getNbFunctionsKeys(); i++) {
            myActionMap.put("fn_"+i+"_Pressed", new FnActionPressed(i));
            myActionMap.put("fn_"+i+"_Released", new FnActionReleased(i));
        }
        
        // Throttle inner window cycling
        myActionMap.put("nextJInternalFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (tf instanceof ThrottleFrame) {
                    ((ThrottleFrame)tf).activateNextJInternalFrame();
                }                
            }            
        });
        myActionMap.put("previousJInternalFrame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (tf instanceof ThrottleFrame) {
                    ((ThrottleFrame)tf).activatePreviousJInternalFrame();
                }                
            }            
        });
        myActionMap.put("showControlPanel", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (tf instanceof ThrottleFrame) {
                    toFront(((ThrottleFrame)tf).getControlPanelJIF());
                }
            }            
        });
        myActionMap.put("showFunctionPanel", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (tf instanceof ThrottleFrame) {
                    toFront(((ThrottleFrame)tf).getFunctionPanelJIF());
                }
            }            
        });
        myActionMap.put("showAddressPanel", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (tf instanceof ThrottleFrame) {
                    toFront(((ThrottleFrame)tf).getAddressPanelJIF());
                }
            }            
        });        
    }
        
    private void resetTpwkc() {
        tpwkc = InstanceManager.getDefault(ThrottlesPreferences.class).getThrottlesKeyboardControls();        
    }
              
    protected void toFront(JInternalFrame jif) {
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
    
    protected void incrementSpeed(DccThrottle throttle, float increment) {
        if (throttle == null) {
            return;
        }
        float speed;
        float curSpeed = throttle.getSpeedSetting();
        if (curSpeed < 0) {
            curSpeed = 0; // restart from 0 if was on emergency stop
        }
        if (tf.isSpeedDisplayContinuous()) {  
            if (throttle.getIsForward()) {
                speed = curSpeed + increment;
                if (speed > -throttle.getSpeedIncrement()/2 && speed < throttle.getSpeedIncrement()/2 ) {
                    speed = 0;
                }
                if (speed < 0) {
                    throttle.setIsForward(false);
                    speed = -speed;
                }
            } else {
                speed = -curSpeed + increment;
                if (speed > -throttle.getSpeedIncrement()/2 && speed < throttle.getSpeedIncrement()/2 ) {
                    speed = 0;
                }                
                if (speed > 0) {
                    throttle.setIsForward(true);
                } else {                        
                    speed = -speed;
                }
            }            
        } else {
            speed = curSpeed + increment;
        }
        if ( speed < throttle.getSpeedIncrement()/2 || speed <0 ) { // force 0 bellow minimum speed
            speed = 0;
        } else if (speed > 1) {
            speed = 1;
        }
        throttle.setSpeedSetting( speed );               
    }

    private class FnActionPressed extends AbstractAction {
        private final int fn;

        FnActionPressed(int fn) {
            this.fn = fn;
        }
        
        @Override
        public void actionPerformed(ActionEvent e) {
            DccThrottle throttle = tf.getFunctionThrottle();
            if ((throttle!=null) && (throttle.getFunctionMomentary(fn))) {
                throttle.setFunction(fn, true );
            } 
        }                
    }
    
    private class FnActionReleased extends AbstractAction {
        private final int fn;

        FnActionReleased(int fn) {
            this.fn = fn;
        }
        
        @Override
        public void actionPerformed(ActionEvent e) {
            DccThrottle throttle = tf.getFunctionThrottle();
            if (throttle!=null) {
                throttle.setFunction(fn, ! throttle.getFunction(fn));
            }
        }                
    }
    
    @Override
    public void propertyChange(PropertyChangeEvent evt) {
        if ((evt == null) || (evt.getPropertyName() == null)) {
            return;
        }
        if (evt.getPropertyName().compareTo("ThrottlePreferences") == 0) {
           resetTpwkc();
        }               
    }
    
    private static final Logger log = LoggerFactory.getLogger(ThrottleControllerUIActions.class);    
}
