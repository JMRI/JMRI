package jmri.jmrit.throttle.actions;

import java.awt.event.ActionEvent;
import java.beans.*;

import javax.swing.AbstractAction;
import javax.swing.ActionMap;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.jmrit.throttle.interfaces.ThrottleControllerUI;
import jmri.jmrit.throttle.preferences.ThrottlesPreferences;
import jmri.jmrit.throttle.preferences.ThrottlesPreferencesWindowKeyboardControls;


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
    // throttle preferences contain some required values
    protected ThrottlesPreferencesWindowKeyboardControls tpwkc;

    protected ActionMap myActionMap;
    
    public ThrottleControllerUIActions(ThrottleControllerUI tf) {
        this.tf = tf;        
        resetTpwkc();
        buildActionMap();
    }

    public ActionMap getActionMap() {
        return myActionMap;
    }

    protected void buildActionMap() {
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
       
    }
        
    private void resetTpwkc() {
        tpwkc = InstanceManager.getDefault(ThrottlesPreferences.class).getThrottlesKeyboardControls();        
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
    
}
