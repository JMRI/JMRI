package jmri.jmrit.roster;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.annotation.CheckForNull;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Sensor;
import java.beans.PropertyChangeListener;
import jmri.Section;
import jmri.implementation.SignalSpeedMap;

import org.jdom2.Element;

/**
 * A class to store a speed profile for a given loco.
 * The speed steps against the profile are on a scale of 0 to 1000,
 * this equates to the float speed x 1000.
 * This allows a single profile to cover different throttle speed step settings.
 * A profile generated for a loco using 28 steps can be used for a throttle with 126 steps.
 */
public class RosterSpeedProfile {

    private RosterEntry _re = null;

    private float overRunTimeReverse = 0.0f;
    private float overRunTimeForward = 0.0f;

    // braking deceleration measured by the braking test, mm/s/s; 0 if not measured
    private float brakingForward = 0.0f;
    private float brakingReverse = 0.0f;
    // braking deceleration at each speed the braking test ran at, mm/s/s by mm/s; empty if not measured
    private TreeMap<Float, Float> brakingBySpeedForward = new TreeMap<>();
    private TreeMap<Float, Float> brakingBySpeedReverse = new TreeMap<>();
    // time from being told to move, from rest, to moving, ms; 0 if not set
    private float startDelayForward = 0.0f;
    private float startDelayReverse = 0.0f;
    // distance the decoder stops in when told speed step 0, with its constant braking distance on, mm; 0 if not set
    private float decoderStopForward = 0.0f;
    private float decoderStopReverse = 0.0f;

    private boolean _hasForwardSpeeds = false;
    private boolean _hasReverseSpeeds = false;

    /**
     * Create a new RosterSpeedProfile.
     * @param re the Roster Entry associated with the profile.
     */
    public RosterSpeedProfile(RosterEntry re) {
        _re = re;
    }

    RosterSpeedProfile(RosterEntry re, RosterSpeedProfile pProfile) {
        this(re);
        if (pProfile == null) {
            return;
        }
        overRunTimeReverse = pProfile.overRunTimeReverse;
        overRunTimeForward = pProfile.overRunTimeForward;
        brakingForward = pProfile.brakingForward;
        brakingReverse = pProfile.brakingReverse;
        brakingBySpeedForward = new TreeMap<>(pProfile.brakingBySpeedForward);
        brakingBySpeedReverse = new TreeMap<>(pProfile.brakingBySpeedReverse);
        startDelayForward = pProfile.startDelayForward;
        startDelayReverse = pProfile.startDelayReverse;
        decoderStopForward = pProfile.decoderStopForward;
        decoderStopReverse = pProfile.decoderStopReverse;
        _hasForwardSpeeds = pProfile._hasForwardSpeeds;
        _hasReverseSpeeds = pProfile._hasReverseSpeeds;
        pProfile.speeds.keySet().stream().forEachOrdered( i -> {
            SpeedStep ss = new SpeedStep();
            ss.setForwardSpeed(pProfile.speeds.get(i).getForwardSpeed());
            ss.setReverseSpeed(pProfile.speeds.get(i).getReverseSpeed());
            speeds.put(i, ss);
        });
    }

    /**
     * Get the RosterEntry associated with the profile.
     * @return the RosterEntry.
     */
    public RosterEntry getRosterEntry() {
        return _re;
    }

    /**
     * Get how long the loco runs on, moving forward, after it is told to
     * change speed: the delay before the change takes effect.
     *
     * @return the time in milliseconds
     */
    public float getOverRunTimeForward() {
        return overRunTimeForward;
    }

    /**
     * Set how long the loco runs on, moving forward, after it is told to
     * change speed.
     *
     * @param dt the time in milliseconds
     */
    public void setOverRunTimeForward(float dt) {
        overRunTimeForward = dt;
    }

    /**
     * Get how long the loco runs on, moving in reverse, after it is told to
     * change speed: the delay before the change takes effect.
     *
     * @return the time in milliseconds
     */
    public float getOverRunTimeReverse() {
        return overRunTimeReverse;
    }

    /**
     * Set how long the loco runs on, moving in reverse, after it is told to
     * change speed.
     *
     * @param dt the time in milliseconds
     */
    public void setOverRunTimeReverse(float dt) {
        overRunTimeReverse = dt;
    }

    /**
     * Get the braking deceleration at a speed: interpolated between the
     * speeds the braking test ran at, where it ran at more than one, so that
     * a decoder whose momentum varies with speed is allowed for; otherwise
     * the single figure of {@link #getBrakingDeceleration(boolean)}.
     *
     * @param forward  true for forward, false for reverse
     * @param speedMms the speed, mm/s
     * @return the deceleration in mm/s/s, or 0 if not measured
     */
    public float getBrakingDeceleration(boolean forward, float speedMms) {
        TreeMap<Float, Float> map = forward ? brakingBySpeedForward : brakingBySpeedReverse;
        if (map.size() < 2) {
            return getBrakingDeceleration(forward);
        }
        Map.Entry<Float, Float> below = map.floorEntry(speedMms);
        Map.Entry<Float, Float> above = map.ceilingEntry(speedMms);
        if (below == null) {
            return above.getValue();
        }
        if (above == null || above.getKey().equals(below.getKey())) {
            return below.getValue();
        }
        float f = (speedMms - below.getKey()) / (above.getKey() - below.getKey());
        return below.getValue() + f * (above.getValue() - below.getValue());
    }

    /**
     * Get the braking deceleration measured at each speed.
     *
     * @param forward true for forward, false for reverse
     * @return mm/s/s by speed in mm/s; empty if not measured at more than one
     *         speed
     */
    public SortedMap<Float, Float> getBrakingBySpeed(boolean forward) {
        return Collections.unmodifiableSortedMap(forward ? brakingBySpeedForward : brakingBySpeedReverse);
    }

    /**
     * Set the braking deceleration measured at each speed. It is kept with
     * the profile.
     *
     * @param forward true for forward
     * @param bySpeed mm/s/s by speed in mm/s; fewer than two speeds clears it
     */
    public void setBrakingBySpeed(boolean forward, Map<Float, Float> bySpeed) {
        TreeMap<Float, Float> map = new TreeMap<>();
        if (bySpeed != null && bySpeed.size() > 1) {
            bySpeed.forEach((s, a) -> {
                if (s > 0.0f && a > 0.0f) {
                    map.put(s, a);
                }
            });
        }
        if (forward) {
            brakingBySpeedForward = map.size() > 1 ? map : new TreeMap<>();
        } else {
            brakingBySpeedReverse = map.size() > 1 ? map : new TreeMap<>();
        }
    }

    /**
     * Get the distance the loco's decoder stops it in when told speed step 0,
     * for a decoder set to stop in a constant distance (such as ESU CV27 bit 7
     * with CV254, or Zimo CV140 2 or 3 with CV141), for a direction.
     *
     * @param forward true for forward, false for reverse
     * @return the distance in mm, or 0 if not set
     */
    public float getDecoderStopDistance(boolean forward) {
        return forward ? decoderStopForward : decoderStopReverse;
    }

    /**
     * Set the distance the loco's decoder stops it in when told speed step
     * 0, measured with its constant braking distance on. It is kept with the
     * profile.
     *
     * @param forward true for forward
     * @param mm      the distance; a negative value is taken as 0
     */
    public void setDecoderStopDistance(boolean forward, float mm) {
        float value = Math.max(0.0f, mm);
        if (forward) {
            decoderStopForward = value;
        } else {
            decoderStopReverse = value;
        }
    }

    /**
     * Get how long the loco takes to start moving after it is told to move
     * from rest, for a direction.
     *
     * @param forward true for forward, false for reverse
     * @return the delay in milliseconds, or 0 if not set
     */
    public float getStartDelay(boolean forward) {
        return forward ? startDelayForward : startDelayReverse;
    }

    /**
     * Set how long the loco takes to start moving after it is told to move
     * from rest, such as a sound decoder's wait for its engine or its
     * blow-off. It is kept with the profile.
     *
     * @param forward true for forward
     * @param ms      the delay in milliseconds; a negative value is taken as 0
     */
    public void setStartDelay(boolean forward, float ms) {
        float value = Math.max(0.0f, ms);
        if (forward) {
            startDelayForward = value;
        } else {
            startDelayReverse = value;
        }
    }

    /**
     * Get the deceleration measured by the speed profile tool's braking test,
     * with the decoder's own momentum, from a speed setting of 0.
     *
     * @param forward true for forward, false for reverse
     * @return the deceleration in mm/s/s, or 0 if not measured
     */
    public float getBrakingDeceleration(boolean forward) {
        return forward ? brakingForward : brakingReverse;
    }

    /**
     * Set the deceleration measured by the braking test. It is kept with the
     * profile only when measured.
     *
     * @param forward true for forward, false for reverse
     * @param mmPerSec2 the deceleration in mm/s/s; 0 or less for not measured
     */
    public void setBrakingDeceleration(boolean forward, float mmPerSec2) {
        float value = (mmPerSec2 > 0.0f && !Float.isInfinite(mmPerSec2)) ? mmPerSec2 : 0.0f;
        if (forward) {
            brakingForward = value;
        } else {
            brakingReverse = value;
        }
    }

    public void clearCurrentProfile() {
        speeds = new TreeMap<>();
    }

    public void deleteStep(Integer step) {
        speeds.remove(step);
    }

    /**
     * Check if the Speed Profile contains Forward Speeds.
     * @return true if forward speeds are present, else false.
     */
    public boolean hasForwardSpeeds() {
        return _hasForwardSpeeds;
    }

    /**
     * Check if the Speed Profile contains Reverse Speeds.
     * @return true if reverse speeds are present, else false.
     */
    public boolean hasReverseSpeeds() {
        return _hasReverseSpeeds;
    }

    /**
     * place / remove SpeedProfile from test mode.
     * reinitializes speedstep trace array
     * @param value true/false
     */
    public void setTestMode(boolean value) {
        synchronized (this){
            profileInTestMode = value;
        }
        testSteps = new ArrayList<>();
    }

    /**
     * Gets the speed step trace array.
     * @return speedstep trace array
     */
    public List<SpeedSetting> getSpeedStepTrace() {
        return testSteps;
    }

    /**
     * Speed conversion Millimetres per second to Miles per hour.
     */
    public static final float MMS_TO_MPH = 0.00223694f;

    /**
     * Speed conversion Millimetres per second to Kilometres per hour.
     */
    public static final float MMS_TO_KPH = 0.0036f;

    /**
     * Returns the scale speed.
     * If Warrant preferences are not a speed, value returns unchanged.
     * @param mms MilliMetres per second.
     * @param factorFastClock true to factor in the Fast Clock ratio, else false.
     * @return scale speed in units specified by Warrant Preferences,
     *         unchanged if Warrant preferences are not a speed.
     */
    public float mmsToScaleSpeed(float mms, boolean factorFastClock) {
        int interp = InstanceManager.getDefault(SignalSpeedMap.class).getInterpretation();
        float scale = InstanceManager.getDefault(SignalSpeedMap.class).getLayoutScale();
        float fastClockFactor = ( factorFastClock ?
            (float)InstanceManager.getDefault(jmri.Timebase.class).userGetRate() : 1 );

        switch (interp) {
            case SignalSpeedMap.SPEED_MPH:
                return mms * scale * MMS_TO_MPH * fastClockFactor;
            case SignalSpeedMap.SPEED_KMPH:
                return mms * scale * MMS_TO_KPH * fastClockFactor;
            case SignalSpeedMap.PERCENT_THROTTLE:
            case SignalSpeedMap.PERCENT_NORMAL:
                return mms;
            default:
                log.warn("MMSToScaleSpeed: Signal Speed Map is not in a scale speed, not modifing.");
                return mms;
        }
    }

    /**
     * Returns the scale speed as a numeric.
     * If Warrant preferences are not a speed, value returns unchanged.
     * Does not factor Fast Clock ratio.
     * @param mms MilliMetres per second
     * @return scale speed in units specified by Warrant Preferences,
     *         unchanged if Warrant preferences are not a speed.
     */
    public float mmsToScaleSpeed(float mms) {
        return mmsToScaleSpeed(mms, false);
    }

    /**
     * Returns the scale speed format as I18N string with the units added given
     * MilliMetres per Second.
     * If the warrant preference is a percentage of
     * normal or throttle will use metres per second.
     * The Fast Clock Ratio is not used in the calculation.
     *
     * @param mms MilliMetres per second
     * @return a string with scale speed and units
     */
    public static String convertMMSToScaleSpeedWithUnits(float mms) {
        return convertMMSToScaleSpeedWithUnits(mms, false);
    }

    /**
     * Returns the scale speed format as I18N string with the units added given
     * MilliMetres per Second.
     * If the warrant preference is a percentage of
     * normal or throttle will use meters per second.
     * The Fast Clock Ratio is not used in the calculation.
     *
     * @param mms MilliMetres per second
     * @param useShortUnits true for mph etc
     * @return a string with scale speed and units
     */
    public static String convertMMSToScaleSpeedWithUnits(float mms, boolean useShortUnits) {
        int interp = InstanceManager.getDefault(SignalSpeedMap.class).getInterpretation();
        float scale = InstanceManager.getDefault(SignalSpeedMap.class).getLayoutScale();
        String formattedWithUnits;
        switch (interp) {
            case SignalSpeedMap.SPEED_MPH:
                String unitsMph;
                if (useShortUnits) {
                    unitsMph = Bundle.getMessage("shortmph");
                } else {
                    unitsMph = Bundle.getMessage("mph");
                }
                formattedWithUnits = String.format(Locale.getDefault(), "%.2f %s", mms * scale * MMS_TO_MPH, unitsMph);
                break;
            case SignalSpeedMap.SPEED_KMPH:
                String unitsKph;
                if (useShortUnits) {
                    unitsKph = Bundle.getMessage("shortkph");
                } else {
                    unitsKph = Bundle.getMessage("kph");
                }
                formattedWithUnits = String.format(Locale.getDefault(), "%.2f %s", mms * scale * MMS_TO_KPH, unitsKph);
                break;
            case SignalSpeedMap.PERCENT_THROTTLE:
            case SignalSpeedMap.PERCENT_NORMAL:
                String unitsMms;
                if (useShortUnits) {
                    unitsMms = Bundle.getMessage("shortmmps");
                } else {
                    unitsMms = Bundle.getMessage("mmps");
                }
                formattedWithUnits = String.format(Locale.getDefault(), "%.2f %s", mms, unitsMms);
                break;
            default:
                log.warn("ScaleSpeedToMMS: Signal Speed Map has no interp, not modifing.");
                formattedWithUnits = String.format( Locale.getDefault(), "%.2f", mms);
        }
        return formattedWithUnits;
    }

    /**
     * Returns the scale speed format as a string with the units added given a
     * throttle setting. and direction.
     * The Fast Clock Ratio is not used in the calculation.
     *
     * @param throttleSetting as percentage of 1.0
     * @param isForward       true or false
     * @return a string with scale speed and units
     */
    public String convertThrottleSettingToScaleSpeedWithUnits(float throttleSetting, boolean isForward) {
        return convertMMSToScaleSpeedWithUnits(getSpeed(throttleSetting, isForward));
    }

    /**
     * MilliMetres per Second given scale speed.
     * The Fast Clock Ratio is not used in the calculation.
     * @param scaleSpeed in MPH or KPH
     * @return MilliMetres per second
     */
    public float convertScaleSpeedToMMS(float scaleSpeed) {
        int interp = InstanceManager.getDefault(SignalSpeedMap.class).getInterpretation();
        float scale = InstanceManager.getDefault(SignalSpeedMap.class).getLayoutScale();
        float mmsSpeed;
        switch (interp) {
            case SignalSpeedMap.SPEED_MPH:
                mmsSpeed = scaleSpeed / scale / MMS_TO_MPH;
                break;
            case SignalSpeedMap.SPEED_KMPH:
                mmsSpeed = scaleSpeed / scale / MMS_TO_KPH;
                break;
            default:
                log.warn("ScaleSpeedToMMS: Signal Speed Map is not in a scale speed, not modifing.");
                mmsSpeed = scaleSpeed;
        }
        return mmsSpeed;
    }

    /**
     * Converts from signal map speed to a throttle setting.
     * The Fast Clock Ratio is not used in the calculation.
     * @param signalMapSpeed value from warrants preferences
     * @param isForward      direction of travel
     * @return throttle setting
     */
    public float getThrottleSettingFromSignalMapSpeed(float signalMapSpeed, boolean isForward) {
        int interp = InstanceManager.getDefault(SignalSpeedMap.class).getInterpretation();
        float throttleSetting = 0.0f;
        switch (interp) {
            case SignalSpeedMap.PERCENT_NORMAL:
            case SignalSpeedMap.PERCENT_THROTTLE:
                throttleSetting = signalMapSpeed / 100.0f;
                break;
            case SignalSpeedMap.SPEED_KMPH:
            case SignalSpeedMap.SPEED_MPH:
                throttleSetting = getThrottleSetting(convertScaleSpeedToMMS(signalMapSpeed), isForward);
                break;
            default:
                log.warn("getThrottleSettingFromSignalMapSpeed: Signal Speed Map interp not supported.");
        }
        return throttleSetting;
    }

    /**
     * Set the speed for the given speed step.
     *
     * @param speedStep the speed step to set
     * @param forward   speed in meters per second for running forward at
     *                  speedStep
     * @param reverse   speed in meters per second for running in reverse at
     *                  speedStep
     */
    public void setSpeed(int speedStep, float forward, float reverse) {
        SpeedStep ss = speeds.computeIfAbsent(speedStep, k -> new SpeedStep());
        ss.setForwardSpeed(forward);
        ss.setReverseSpeed(reverse);
        if (forward > 0.0f) {
            _hasForwardSpeeds = true;
        }
        if (reverse > 0.0f) {
            _hasReverseSpeeds = true;
        }
    }

    public SpeedStep getSpeedStep(float speed) {
        int iSpeedStep = Math.round(speed * 1000);
        return speeds.get(iSpeedStep);
    }

    public void setForwardSpeed(float speedStep, float forward) {
        if (forward > 0.0f) {
            _hasForwardSpeeds = true;
        } else {
            return;
        }
        int iSpeedStep = Math.round(speedStep * 1000);
        speeds.computeIfAbsent(iSpeedStep, k -> new SpeedStep()).setForwardSpeed(forward);
    }

    /**
     * Merge raw throttleSetting value with an existing profile SpeedStep if
     * key for the throttleSetting is within the speedIncrement of the SpeedStep.
     * @param throttleSetting raw throttle setting value
     * @param speed track speed
     * @param speedIncrement throttle's speed step increment.
     */
    public void setForwardSpeed(float throttleSetting, float speed, float speedIncrement) {
        if (throttleSetting> 0.0f) {
            _hasForwardSpeeds = true;
        } else {
            return;
        }
        int key;
        Entry<Integer, SpeedStep> entry = findEquivalentEntry (throttleSetting, speedIncrement);
        if (entry != null) {    // close keys. i.e. resolve to same throttle step
            float value = entry.getValue().getForwardSpeed();
            speed = (speed + value) / 2;
            key = entry.getKey();
        } else {    // nothing close. make new entry
            key = Math.round(throttleSetting * 1000);
        }
        speeds.computeIfAbsent(key, k -> new SpeedStep()).setForwardSpeed(speed);
    }

    @CheckForNull
    private Entry<Integer, SpeedStep> findEquivalentEntry (float throttleSetting, float speedIncrement) {
        // search through table until end for an entry is found whose key / 1000
        // is within the speedIncrement of the throttleSetting
        // Note there may be zero values interspersed in the tree
        Entry<Integer, SpeedStep> entry = speeds.firstEntry();
        if (entry == null) {
            return null;
        }
        int key = entry.getKey();
        while (entry != null) {
            entry = speeds.higherEntry(key);
            if (entry != null) {
                float speed = entry.getKey();
                if (Math.abs(speed/1000.0f - throttleSetting) <= speedIncrement) {
                    return entry;
                }
                key = entry.getKey();
            }
        }
        return null;
    }

    /**
     * Merge raw throttleSetting value with an existing profile SpeedStep if
     * key for the throttleSetting is within the speedIncrement of the SpeedStep.
     * @param throttleSetting raw throttle setting value
     * @param speed track speed
     * @param speedIncrement throttle's speed step increment.
     */
    public void setReverseSpeed(float throttleSetting, float speed, float speedIncrement) {
        if (throttleSetting> 0.0f) {
            _hasReverseSpeeds = true;
        } else {
            return;
        }
        int key;
        Entry<Integer, SpeedStep> entry = findEquivalentEntry (throttleSetting, speedIncrement);
        if (entry != null) {    // close keys. i.e. resolve to same throttle step
            float value = entry.getValue().getReverseSpeed();
            speed = (speed + value) / 2;
            key = entry.getKey();
        } else {    // nothing close. make new entry
            key = Math.round(throttleSetting * 1000);
        }
        speeds.computeIfAbsent(key, k -> new SpeedStep()).setReverseSpeed(speed);
    }

    public void setReverseSpeed(float speedStep, float reverse) {
        if (reverse > 0.0f) {
            _hasReverseSpeeds = true;
        } else {
            return;
        }
        int iSpeedStep = Math.round(speedStep * 1000);
        speeds.computeIfAbsent(iSpeedStep, k -> new SpeedStep()).setReverseSpeed(reverse);
    }

    /**
     * return the forward speed in milli-meters per second for a given
     * percentage throttle
     *
     * @param speedStep which is actual percentage throttle
     * @return MilliMetres per second using straight line interpolation for
     *         missing points
     */
    public float getForwardSpeed(float speedStep) {
        int iSpeedStep = Math.round(speedStep * 1000);
        if (iSpeedStep <= 0 || !_hasForwardSpeeds) {
            return 0.0f;
        }
        // Note there may be zero values interspersed in the tree
        if (speeds.containsKey(iSpeedStep)) {
            float speed = speeds.get(iSpeedStep).getForwardSpeed();
            if (speed > 0.0f) {
                return speed;
            }
        }
        log.trace("no exact match forward for {}", iSpeedStep);
        float lower = 0.0f;
        float higher = 0.0f;
        int highStep = iSpeedStep;
        int lowStep = iSpeedStep;

        Entry<Integer, SpeedStep> entry = speeds.higherEntry(highStep);
        while (entry != null && higher <= 0.0f) {
            highStep = entry.getKey();
            float value = entry.getValue().getForwardSpeed();
            if (value > 0.0f) {
                higher = value;
            }
            entry = speeds.higherEntry(highStep);
        }
        boolean nothingHigher = (higher <= 0.0f);

        entry = speeds.lowerEntry(lowStep);
        while (entry != null && lower <= 0.0f) {
            lowStep = entry.getKey();
            float value = entry.getValue().getForwardSpeed();
            if (value > 0.0f) {
                lower = value;
            }
            entry = speeds.lowerEntry(lowStep);
        }
        log.trace("lowStep={}, lower={} highStep={} higher={} for iSpeedStep={}",
                lowStep, lower, highStep, higher, iSpeedStep);
        if (lower <= 0.0f) {      // nothing lower
            if (nothingHigher) {
                log.error("Nothing in speed Profile");
                return 0.0f;       // no forward speeds at all
            }
            return higher * iSpeedStep / highStep;
        }
        if (nothingHigher) {
//            return lower * (1.0f + (iSpeedStep - lowStep) / (1000.0f - lowStep));
            return lower + (iSpeedStep - lowStep) * lower / lowStep;
        }

        float valperstep = (higher - lower) / (highStep - lowStep);

        return lower + (valperstep * (iSpeedStep - lowStep));
    }

    /**
     * return the reverse speed in millimetres per second for a given percentage
     * throttle
     *
     * @param speedStep percentage of throttle 0.nnn
     * @return millimetres per second
     */
    public float getReverseSpeed(float speedStep) {
        int iSpeedStep = Math.round(speedStep * 1000);
        if (iSpeedStep <= 0 || !_hasReverseSpeeds) {
            return 0.0f;
        }
        if (speeds.containsKey(iSpeedStep)) {
            float speed = speeds.get(iSpeedStep).getReverseSpeed();
            if (speed > 0.0f) {
                return speed;
            }
        }
        log.trace("no exact match reverse for {}", iSpeedStep);
        float lower = 0.0f;
        float higher = 0.0f;
        int highStep = iSpeedStep;
        int lowStep = iSpeedStep;
        // Note there may be zero values interspersed in the tree

        Entry<Integer, SpeedStep> entry = speeds.higherEntry(highStep);
        while (entry != null && higher <= 0.0f) {
            highStep = entry.getKey();
            float value = entry.getValue().getReverseSpeed();
            if (value > 0.0f) {
                higher = value;
            }
            entry = speeds.higherEntry(highStep);
        }
        boolean nothingHigher = (higher <= 0.0f);
        entry = speeds.lowerEntry(lowStep);
        while (entry != null && lower <= 0.0f) {
            lowStep = entry.getKey();
            float value = entry.getValue().getReverseSpeed();
            if (value > 0.0f) {
                lower = value;
            }
            entry = speeds.lowerEntry(lowStep);
        }
        log.trace("lowStep={}, lower={} highStep={} higher={} for iSpeedStep={}",
                lowStep, lower, highStep, higher, iSpeedStep);
        if (lower <= 0.0f) {      // nothing lower
            if (nothingHigher) {
                log.error("Nothing in speed Profile");
                return 0.0f;       // no reverse speeds at all
            }
            return higher * iSpeedStep / highStep;
        }
        if (nothingHigher) {
            return lower * (1.0f + (iSpeedStep - lowStep) / (1000.0f - lowStep));
        }

        float valperstep = (higher - lower) / (highStep - lowStep);

        return lower + (valperstep * (iSpeedStep - lowStep));
    }

    /**
     * Get the approximate time a loco may travel a given distance at a given
     * speed step.
     *
     * @param isForward true if loco is running forward; false otherwise
     * @param speedStep the desired speed step
     * @param distance  the desired distance in millimeters
     * @return the approximate time in seconds
     */
    public float getDurationOfTravelInSeconds(boolean isForward, float speedStep, int distance) {
        float spd;
        if (isForward) {
            spd = getForwardSpeed(speedStep);
        } else {
            spd = getReverseSpeed(speedStep);
        }
        if (spd < 0.0f) {
            log.error("Speed not available to compute duration of travel");
            return 0.0f;
        }
        return (distance / spd);
    }

    /**
     * Get the approximate distance a loco may travel a given duration at a
     * given speed step.
     *
     * @param isForward true if loco is running forward; false otherwise
     * @param speedStep the desired speed step
     * @param duration  the desired time in seconds
     * @return the approximate distance in millimeters
     */
    public float getDistanceTravelled(boolean isForward, float speedStep, float duration) {
        float spd;
        if (isForward) {
            spd = getForwardSpeed(speedStep);
        } else {
            spd = getReverseSpeed(speedStep);
        }
        if (spd < 0.0f) {
            log.error("Speed not available to compute distance travelled");
            return 0.0f;
        }
        return Math.abs(spd * duration);
    }

    /*
     * ============================================================
     * Distance-based stopping API (public) - Stop to zero over a given distance
     * (mm) - Approach to min reliable speed over a distance, then stop at
     * sensor Notes: - Executes via RosterSpeedProfile's own stepQueue/stopTimer
     * (H2/4A). - Overrun compensation ONLY for stop-to-zero (H4). - Optional
     * speedFactor pre-divide supported (H3 / 4B).
     * ============================================================
     */

    /**
     * Plan and execute a stop-to-zero over a given distance (actual
     * millimetres).
     *
     * @param t          The DccThrottle to drive
     * @param distanceMm Distance in mm ({@code >=} 0)
     */
    public void planStopToZeroOverDistance(DccThrottle t, float distanceMm) {
        planStopToZeroOverDistance(t, distanceMm, /* speedFactor */ 1.0f);
    }

    /**
     * Plan and execute a stop-to-zero over a given distance (actual
     * millimetres), with an optional external speed factor pre-divide (see
     * AutoActiveTrain behaviour).
     *
     * @param t           The DccThrottle to drive
     * @param distanceMm  Distance in mm ({@code >=} 0)
     * @param speedFactor If {@code >} 0, throttle commands are divided by this
     *                    factor before enqueuing.
     */
    public void planStopToZeroOverDistance(DccThrottle t, float distanceMm, float speedFactor) {
        planDistanceSchedule(t, distanceMm, /* toMinOnly */ false, speedFactor, false);
    }

    /**
     * Plan and execute a stop-to-zero over a given distance, optionally as
     * earlier versions of JMRI planned it.
     *
     * @param t           The DccThrottle to drive
     * @param distanceMm  Distance in mm ({@code >=} 0)
     * @param speedFactor If {@code >} 0, throttle commands are divided by this
     *                    factor before enqueuing.
     * @param asBefore    true to read the overrun times as seconds, as earlier
     *                    versions did; false to read them as milliseconds
     */
    public void planStopToZeroOverDistance(DccThrottle t, float distanceMm, float speedFactor, boolean asBefore) {
        planDistanceSchedule(t, distanceMm, /* toMinOnly */ false, speedFactor, asBefore);
    }

    /**
     * Plan and execute an approach to the minimum reliable operating speed over
     * the given distance, then hold that speed. Stopping, for example when a
     * stopping sensor goes active, is for the caller.
     *
     * @param t           The DccThrottle to drive
     * @param distanceMm  Distance in mm ({@code >=} 0)
     * @param speedFactor If {@code >} 0, throttle commands are divided by this
     *                    factor before enqueuing.
     */
    public void planApproachToMinOverDistance(DccThrottle t, float distanceMm, float speedFactor) {
        planDistanceSchedule(t, distanceMm, /* toMinOnly */ true, speedFactor, false);
    }

    /**
     * Plan and execute an approach to the minimum reliable operating speed over
     * the given distance, optionally as earlier versions of JMRI planned it.
     *
     * @param t           The DccThrottle to drive
     * @param distanceMm  Distance in mm ({@code >=} 0)
     * @param speedFactor If {@code >} 0, throttle commands are divided by this
     *                    factor before enqueuing.
     * @param asBefore    true to hold the last planned setting, a little above
     *                    the minimum, as earlier versions did; false to end
     *                    on the minimum reliable setting
     */
    public void planApproachToMinOverDistance(DccThrottle t, float distanceMm, float speedFactor, boolean asBefore) {
        planDistanceSchedule(t, distanceMm, /* toMinOnly */ true, speedFactor, asBefore);
    }

    /**
     * Plan and execute an approach to the minimum reliable operating speed over
     * the given distance, then stop when the supplied sensor transitions to
     * ACTIVE.
     *
     * @param t          The DccThrottle to drive
     * @param distanceMm Distance in mm ({@code >=} 0)
     * @param stopSensor The sensor on which to stop (must not be null)
     * @deprecated since 5.17.5; use {@link #planApproachToMinOverDistance(DccThrottle, float, float)}
     *             and stop the train when the sensor goes active
     */
    @Deprecated(since = "5.17.5", forRemoval = true)
    public void planApproachToMinOverDistanceThenStopBySensor(
            DccThrottle t, float distanceMm, jmri.Sensor stopSensor) {
        planApproachToMinOverDistanceThenStopBySensor(t, distanceMm, stopSensor, /*
                                                                                  * speedFactor
                                                                                  */ 1.0f);
    }

    /**
     * Plan and execute an approach to the minimum reliable operating speed over
     * the given distance, then stop when the supplied sensor transitions to
     * ACTIVE. Supports optional speed factor pre-divide.
     *
     * @param t           The DccThrottle to drive
     * @param distanceMm  Distance in mm ({@code >=} 0)
     * @param stopSensor  The sensor on which to stop (must not be null)
     * @param speedFactor If {@code >} 0, throttle commands are divided by this
     *                    factor before enqueuing.
     * @deprecated since 5.17.5; use {@link #planApproachToMinOverDistance(DccThrottle, float, float)}
     *             and stop the train when the sensor goes active
     */
    @Deprecated(since = "5.17.5", forRemoval = true)
    public void planApproachToMinOverDistanceThenStopBySensor(
            DccThrottle t, float distanceMm, jmri.Sensor stopSensor, float speedFactor) {
        jmri.util.LoggingUtil.deprecationWarning(log, "planApproachToMinOverDistanceThenStopBySensor");
        if (stopSensor == null) {
            log.warn("planApproachToMin... called with null stopSensor; forcing immediate stop.");
            if (t != null)
                t.setSpeedSetting(0.0f);
            return;
        }
        // Stash the sensor + a one-shot listener; finishChange() removes any leftover listener.
        approachStopSensor = stopSensor;
        approachStopSensorListener = (java.beans.PropertyChangeEvent e) -> {
            if ("KnownState".equals(e.getPropertyName())) {
                try {
                    if (((Integer) e.getNewValue()).intValue() == jmri.Sensor.ACTIVE) {
                        if (_throttle != null) {
                            lastIssuedSpeedSetting = 0.0f;
                            _throttle.setSpeedSetting(0.0f);
                        }
                        finishChange(); // also detaches this listener
                    }
                } catch (RuntimeException ex) {
                    log.warn("Stop-by-sensor handler failed; forcing stop.", ex);
                    try {
                        if (_throttle != null)
                            _throttle.setSpeedSetting(0.0f);
                    } catch (Exception ex2) {
                        log.debug("Stop-by-sensor handler could not force stop.", ex2);
                    }
                    finishChange();
                }
            }
        };
        approachStopSensor.addPropertyChangeListener(approachStopSensorListener);

        planDistanceSchedule(t, distanceMm, /* toMinOnly */ true, speedFactor, false);
    }

    /*
     * ============================================================ Helpers for
     * distance planning (mirrors inner controller logic)
     * ============================================================
     */

    /** Clamp helper for throttle percentage. */
    private static float clampPct(float pct) {
        if (pct < 0.0f)
            return 0.0f;
        if (pct > 1.0f)
            return 1.0f;
        return pct;
    }

    /**
     * Invert the roster profile: map target speed (mm/s) -> throttle % via
     * bisection.
     */
    private float throttleForSpeedMms(final float targetMms, final boolean forward,
            final float minPct, final float maxPct) {
        float lo = clampPct(minPct);
        float hi = clampPct(maxPct);
        // Guard: if target is below/above bracket, return bracket end
        float loMms = getSpeed(lo, forward);
        float hiMms = getSpeed(hi, forward);
        if (targetMms <= loMms)
            return lo;
        if (targetMms >= hiMms)
            return hi;

        float x = 0.5f * (lo + hi);
        for (int i = 0; i < 18; i++) { // ~0.004 resolution
            x = 0.5f * (lo + hi);
            float xmms = getSpeed(x, forward);
            if (xmms < targetMms)
                lo = x;
            else
                hi = x;
        }
        return clampPct(x);
    }

    /**
     * Core planner: builds a constant-deceleration throttle schedule to reach
     * either: - zero speed exactly at distance (toMinOnly=false), applying
     * overrun compensation; or - minimum reliable operating speed at distance
     * (toMinOnly=true), then waits for stopSensor. Executes via this profile's
     * own stepQueue/stopTimer (H2/4A).
     */
    private void planDistanceSchedule(DccThrottle t, float distanceMm, boolean toMinOnly, float speedFactor,
            boolean asBefore) {
        if (t == null) {
            log.warn("planDistanceSchedule called with null throttle; ignoring.");
            return;
        }
        final long askedNanos = System.nanoTime();
        // Do not clobber caller-configured min/max limits; just read them
        final float minPct = this.minReliableOperatingSpeed; // 0..1
        final float maxPct = this.maxOperatingSpeed; // 0..1
        final boolean forward = t.getIsForward();

        // Kill any running timer WITHOUT resetting limits (avoid finishChange() here).
        if (stopTimer != null) {
            stopTimer.stop();
            stopTimer = null;
        }
        synchronized (this) {
            stepQueue = new LinkedList<>();
        }

        _throttle = t;
        // Seed the "effective current" with a quantized value to avoid relying on getSpeedSetting() semantics.
        lastIssuedSpeedSetting = quantizeToSpeedStep(_throttle, clampPct(_throttle.getSpeedSetting()));
        planSecondsWithDecoder = 0.0f;

        // Apply a safe speedFactor
        float speedFactorSafe = (speedFactor > 0.0f) ? speedFactor : 1.0f;

        if (distanceMm <= 0.0f) {
            if (toMinOnly) {
                // Assert crawl and return; sensor listener (if any) will stop us.
                float vMin = getSpeed(Math.max(0.0f, minPct), forward);
                float thrMin = throttleForSpeedMms(vMin, forward, minPct, maxPct);
                thrMin = clampPct(thrMin / speedFactorSafe);
                thrMin = quantizeToSpeedStep(_throttle, thrMin);
                lastIssuedSpeedSetting = thrMin;
                _throttle.setSpeedSetting(thrMin);
                return;
            } else {
                lastIssuedSpeedSetting = 0.0f;
                _throttle.setSpeedSetting(0.0f);
                return;
        }
        }

        // Current speed (mm/s) from quantized speed setting
        float thrNow = lastIssuedSpeedSetting;
        float v0 = getSpeed(thrNow, forward);
        float vMin = getSpeed(Math.max(0.0f, minPct), forward);
        float vMax = getSpeed(Math.min(1.0f, maxPct), forward);

        // If caller asked for approach-to-min but the configured minimum is effectively zero,
        // then "approach to min" equals "stop to zero".
        if (toMinOnly && vMin <= 0.0f) {
            log.warn("planDistanceSchedule: minReliableOperatingSpeed=0; falling back to stop-to-zero over distance");
            toMinOnly = false;
        }

        // Clamp v0 into [vMin, vMax] to reflect realistic low/high bounds
        if (v0 < vMin)
            v0 = vMin;
        if (v0 > vMax)
            v0 = vMax;

        // Adjust target distance for overrun ONLY for stop-to-zero.
        float s = distanceMm;
        if (!toMinOnly) {
            // the overrun times are in milliseconds, as calculateInitialOverRun
            // reads them; earlier versions read them here as seconds
            float overrunSec = (forward ? getOverRunTimeForward() : getOverRunTimeReverse())
                    / (asBefore ? 1.0f : 1000.0f);
            if (overrunSec < 0.0f)
                overrunSec = 0.0f;
            s = s - (vMin * overrunSec);
            if (s < Math.max(0.0f, 0.5f * vMin)) {
                s = Math.max(0.0f, 0.5f * vMin);
        }
        }

        // If no distance effectively remains, set terminal target right away
        if (s <= 0.0f) {
            if (toMinOnly) {
                float thrMin = throttleForSpeedMms(vMin, forward, minPct, maxPct);
                thrMin = clampPct(thrMin / speedFactorSafe);
                thrMin = quantizeToSpeedStep(_throttle, thrMin);
                lastIssuedSpeedSetting = thrMin;
                _throttle.setSpeedSetting(thrMin);
            } else {
                lastIssuedSpeedSetting = 0.0f;
                _throttle.setSpeedSetting(0.0f);
        }
            return;
        }

        java.util.LinkedList<SpeedSetting> plan = planSteps(v0, vMin, s, toMinOnly, forward, minPct, maxPct,
                speedFactorSafe, asBefore);
        if (!asBefore) {
            plan = allowForDecoderMomentum(plan, lastIssuedSpeedSetting, v0, vMin, s, toMinOnly, forward, minPct,
                    maxPct, speedFactorSafe);
        }
        long planningMs = (System.nanoTime() - askedNanos) / 1_000_000L;
        synchronized (this) {
            // the loco has run on at its old speed meanwhile: made up as for steps that run late
            stepsLateMs = planningMs < PLANNING_IGNORED_MS ? 0L : planningMs;
        }
        runPlan(plan);
    }

    /** The time planning a stop may take before it is allowed for, ms. */
    private static final int PLANNING_IGNORED_MS = 50;

    /**
     * A part of a run planned in legs: the loco's speed changes evenly from
     * the speed before the leg to the leg's end speed over its distance.
     * Where the two are the same, the loco holds the speed.
     *
     * @since 5.19.4
     */
    public static final class SpeedLeg {

        private final float endSpeed;
        private final float distance;

        /**
         * @param endSpeed the speed at the end of the leg, mm/s
         * @param distance the length of the leg, mm
         */
        public SpeedLeg(float endSpeed, float distance) {
            this.endSpeed = endSpeed;
            this.distance = distance;
        }

        /**
         * @return the speed at the end of the leg, mm/s
         */
        public float getEndSpeed() {
            return endSpeed;
        }

        /**
         * @return the length of the leg, mm
         */
        public float getDistance() {
            return distance;
        }

        @Override
        public String toString() {
            return Math.round(distance) + "mm to " + Math.round(endSpeed) + "mm/s";
        }
    }

    /**
     * Plan and execute a run in legs, each a speed held over a distance or
     * an even slowing to a lower speed over a distance. Each slowing is
     * planned as {@link #planApproachToMinOverDistance(DccThrottle, float, float)}
     * plans one, with the decoder's momentum allowed for in the same way, so
     * that the loco is at the leg's speed by the end of the leg; the speed is
     * then held until the loco has covered the leg.
     *
     * @param t              the throttle to drive
     * @param startMms       the speed the loco is taken to start the run at,
     *                       mm/s: the speed it is at, or a higher one, which
     *                       it is sent at once where the first leg holds it
     * @param decoderSetting the speed setting the loco's decoder is taken to
     *                       be at as the run begins: above the setting last
     *                       sent, where the decoder is still slowing to that
     *                       by its momentum
     *                       ({@link #getDecoderSettingAfter}); below 0 for
     *                       the setting last sent
     * @param legs           the legs, in order
     * @param thenStop       true to stop the loco at the end of the last leg;
     *                       false to leave it at the last leg's speed
     * @since 5.19.4
     */
    public void planLegsOverDistance(DccThrottle t, float startMms, float decoderSetting,
            java.util.List<SpeedLeg> legs, boolean thenStop) {
        if (t == null) {
            log.warn("planLegsOverDistance called with null throttle; ignoring.");
            return;
        }
        final float minPct = this.minReliableOperatingSpeed;
        final float maxPct = this.maxOperatingSpeed;
        final boolean forward = t.getIsForward();
        // as planDistanceSchedule: stop a running timer without resetting the limits
        if (stopTimer != null) {
            stopTimer.stop();
            stopTimer = null;
        }
        synchronized (this) {
            stepQueue = new LinkedList<>();
        }
        _throttle = t;
        lastIssuedSpeedSetting = quantizeToSpeedStep(_throttle, clampPct(_throttle.getSpeedSetting()));

        java.util.LinkedList<SpeedSetting> plan = new java.util.LinkedList<>();
        final int minCmdMs = getEffectiveMinCommandIntervalMs();
        float speed = startMms; // the speed the plan has the loco at
        // the setting the decoder is at as a leg begins
        float decoderAt = decoderSetting >= 0.0f ? clampPct(decoderSetting) : lastIssuedSpeedSetting;
        for (SpeedLeg leg : legs) {
            float endSetting = quantizeToSpeedStep(_throttle,
                    clampPct(throttleForSpeedMms(leg.getEndSpeed(), forward, minPct, maxPct)));
            float endSpeed = getSpeed(endSetting, forward); // the speed of the setting sent
            if (leg.getEndSpeed() >= speed) {
                if (leg.getDistance() > 0.0f && endSpeed > 0.0f) {
                    plan.add(new SpeedSetting(endSetting,
                            Math.max(1, Math.round(leg.getDistance() / endSpeed * 1000.0f)), false));
                }
            } else {
                java.util.LinkedList<SpeedSetting> steps = planSteps(speed, leg.getEndSpeed(), leg.getDistance(), true,
                        forward, minPct, maxPct, 1.0f, false);
                float decoderSpeed = getSpeed(decoderAt, forward);
                steps = allowForDecoderMomentum(steps, decoderAt, decoderSpeed, leg.getEndSpeed(), leg.getDistance(),
                        true, forward, minPct, maxPct, 1.0f);
                // the last command is the leg's end setting; before it the commands take this long
                int commandsMs = 0;
                for (SpeedSetting step : steps.subList(0, steps.size() - 1)) {
                    commandsMs += step.getDuration();
                }
                float[] reached = followWithDecoder(steps, decoderAt, decoderSpeed, forward,
                        decoderMomentumSeconds(forward, decoderSpeed));
                // held from when it is sent until the loco, by then at its speed, has covered the leg
                float holdMs = reached[1] * 1000.0f - commandsMs;
                if (endSpeed > 0.0f) {
                    holdMs += (leg.getDistance() - reached[0]) / endSpeed * 1000.0f;
                }
                SpeedSetting end = steps.removeLast();
                steps.add(new SpeedSetting(end.getSpeedStep(), Math.max(1, Math.round(holdMs)), false));
                plan.addAll(steps);
            }
            speed = leg.getEndSpeed();
            decoderAt = endSetting;
        }
        if (thenStop) {
            plan.add(new SpeedSetting(0.0f, Math.max(minCmdMs, 50), false));
        }
        if (plan.isEmpty()) {
            return;
        }
        runPlan(plan);
    }

    /**
     * How far a loco runs while its decoder slows it from one speed to a
     * lower one, sent the lower speed at once: by the deceleration the
     * braking test measured, where it has been run; otherwise by its CV4 as
     * the roster entry has it, in the decoder's own units.
     *
     * @param t       the loco's throttle
     * @param fromMms the speed it is at, mm/s
     * @param toMms   the speed it is sent, mm/s; 0 for a stand
     * @return the distance, mm; 0 where the decoder's momentum isn't known,
     *         or a function that turns it off is on
     * @since 5.19.4
     */
    public float getDecoderSlowingDistance(DccThrottle t, float fromMms, float toMms) {
        if (t == null || fromMms <= toMms || momentumTurnedOff(t)) {
            return 0.0f;
        }
        boolean forward = t.getIsForward();
        boolean measured = getBrakingDeceleration(forward, fromMms) > 0.0f;
        float momentumSeconds = measured ? 0.0f : decoderSeconds().deceleration;
        if (!measured && momentumSeconds <= 0.0f) {
            return 0.0f;
        }
        java.util.List<SpeedSetting> sent = new java.util.ArrayList<>();
        sent.add(new SpeedSetting(toMms > 0.0f ? getThrottleSetting(toMms, forward) : 0.0f, 1, false));
        return followWithDecoder(sent, getThrottleSetting(fromMms, forward), fromMms, forward, momentumSeconds)[0];
    }

    /**
     * @return the time the decoder takes from full speed to a stand, where
     *         a plan is followed through by it; 0 to follow it through by
     *         the deceleration the braking test measured, or where the
     *         decoder's momentum isn't known or is turned off
     */
    private float decoderMomentumSeconds(boolean forward, float speedMms) {
        if (momentumTurnedOff() || getBrakingDeceleration(forward, speedMms) > 0.0f) {
            return 0.0f;
        }
        return Math.max(0.0f, decoderSeconds().deceleration);
    }

    /**
     * The speed setting a loco's decoder has got to, a time after it was at
     * one setting and was sent another. A decoder sent a lower speed slows
     * to it by the deceleration the braking test measured, where it has been
     * run, otherwise at the rate of its CV4; one sent a higher speed speeds
     * up at the rate of its CV3; both CVs as the roster entry's file has
     * them, in the decoder's own units. Where its momentum isn't known, or a
     * function that turns it off is on, the decoder is taken to be at the
     * setting sent at once.
     * <p>
     * It takes no lock, so that a train's decoder can be followed from
     * whichever thread sends its speeds.
     *
     * @param t           the loco's throttle
     * @param fromSetting the setting the decoder was at, 0 to 1
     * @param sentSetting the setting it was sent then, 0 to 1
     * @param seconds     the time since
     * @return the setting the decoder is taken to be at: between the two,
     *         or the one sent
     * @since 5.19.4
     */
    public float getDecoderSettingAfter(DccThrottle t, float fromSetting, float sentSetting, float seconds) {
        float from = clampPct(fromSetting);
        float sent = clampPct(sentSetting);
        if (t == null || Float.compare(from, sent) == 0 || momentumTurnedOff(t)) {
            return sent;
        }
        if (seconds <= 0.0f) {
            return from;
        }
        if (from < sent) {
            float acceleration = decoderSeconds().acceleration;
            return acceleration > 0.0f ? Math.min(sent, from + seconds / acceleration) : sent;
        }
        boolean forward = t.getIsForward();
        float speed = getSpeed(from, forward);
        if (getBrakingDeceleration(forward, speed) <= 0.0f) {
            float deceleration = decoderSeconds().deceleration;
            return deceleration > 0.0f ? Math.max(sent, from - seconds / deceleration) : sent;
        }
        // by the deceleration the braking test measured, which changes with the speed
        float sentSpeed = sent > 0.0f ? getSpeed(sent, forward) : 0.0f;
        float left = seconds;
        while (left > 0.0f && speed > sentSpeed) {
            float deceleration = getBrakingDeceleration(forward, speed);
            if (deceleration <= 0.0f) {
                return sent;
            }
            float slice = Math.min(left, MOMENTUM_SLICE_SECONDS);
            speed -= deceleration * slice;
            left -= slice;
        }
        return speed > sentSpeed ? Math.max(sent, Math.min(from, getThrottleSetting(speed, forward))) : sent;
    }

    /** The decoder's own momentum, as the roster entry's file had it when it was read. */
    private static final class DecoderSeconds {

        /** Seconds from a stand to full speed, by CV3; 0 if not known. */
        final float acceleration;
        /** Seconds from full speed to a stand, by CV4; 0 if not known. */
        final float deceleration;
        final long fileModified;
        final long fileLength;

        DecoderSeconds(float acceleration, float deceleration, long fileModified, long fileLength) {
            this.acceleration = acceleration;
            this.deceleration = deceleration;
            this.fileModified = fileModified;
            this.fileLength = fileLength;
        }
    }

    // as last read; an approach to a stop asks many times in planning one stop, and a train's decoder is
    // followed at every speed it is sent, so the file is read again only when it has changed
    private volatile DecoderSeconds decoderSecondsRead = null;

    /**
     * @return the time the decoder takes between a stand and full speed, as
     *         the roster entry's file has its CV3 and CV4
     *         ({@link DecoderMomentumUnits}); read from the file when it
     *         has changed since it was last read
     */
    private DecoderSeconds decoderSeconds() {
        long modified = 0L;
        long length = 0L;
        RosterEntry re = _re;
        if (re != null && re.getFileName() != null
                && InstanceManager.getNullableDefault(RosterConfigManager.class) != null) {
            java.io.File file = new java.io.File(Roster.getDefault().getRosterFilesLocation() + re.getFileName());
            modified = file.lastModified();
            length = file.length();
        }
        DecoderSeconds read = decoderSecondsRead;
        if (read == null || read.fileModified != modified || read.fileLength != length) {
            read = new DecoderSeconds(DecoderMomentumUnits.accelerationSeconds(re),
                    DecoderMomentumUnits.decelerationSeconds(re), modified, length);
            decoderSecondsRead = read;
        }
        return read;
    }

    /**
     * The commands that slow a loco evenly over a distance, from a speed to
     * a stand or to its minimum reliable speed, if it followed each command
     * at once.
     */
    private java.util.LinkedList<SpeedSetting> planSteps(float v0, float vMin, float s, boolean toMinOnly,
            boolean forward, float minPct, float maxPct, float speedFactorSafe, boolean asBefore) {
        // Constant deceleration to meet distance at v=0 (or to vMin then hold).
        final int internalSliceMs = 50; // internal integration resolution
        final float dt = internalSliceMs / 1000.0f;
        final int minCmdMs = getEffectiveMinCommandIntervalMs();

        float a; // mm/s^2
        if (!toMinOnly) {
            a = (v0 > 0.0f) ? -(v0 * v0) / (2.0f * s) : 0.0f;
        } else {
            a = (v0 > vMin && s > 0.0f) ? -((v0 * v0) - (vMin * vMin)) / (2.0f * s) : 0.0f;
        }

        java.util.LinkedList<SpeedSetting> plan = new java.util.LinkedList<>();
        float travelled = 0.0f;
        float v = v0;

        // Bucket accumulator to enforce command rate limiting without materially changing the integrated distance.
        int bucketMs = 0;
        float bucketSpeedTime = 0.0f; // sum of (mms * seconds)

        while (travelled < s) {
            float remaining = s - travelled;
            float stepDt = dt;
            if (toMinOnly && v > vMin && a != 0.0f) {
                float tToMin = (v - vMin) / Math.abs(a);
                if (tToMin > 0.0f && tToMin < stepDt)
                    stepDt = tToMin;
            }

            // Predict next speed
            float vNext;
            if (!toMinOnly) {
                vNext = Math.max(0.0f, v + a * stepDt);
            } else {
                float raw = v + a * stepDt;
                vNext = (raw >= vMin) ? raw : vMin;
            }

            float vStart = v;
            float vEnd = vNext;
            if (toMinOnly) {
                if (vStart < vMin)
                    vStart = vMin;
                if (vEnd < vMin)
                    vEnd = vMin;
            }
            float vMid = 0.5f * (vStart + vEnd);
            if (vMid < 0.0f)
                vMid = 0.0f;

            // Distance in this slice
            float deltaS;
            if (!toMinOnly) {
                deltaS = v * stepDt + 0.5f * a * stepDt * stepDt;
            } else if (a != 0.0f && v > vMin && vNext >= vMin) {
                deltaS = v * stepDt + 0.5f * a * stepDt * stepDt;
            } else {
                deltaS = vMin * stepDt;
            }
            if (deltaS < 0.0f)
                deltaS = 0.0f;

            // If this slice would overshoot, shorten to land exactly.
            if (deltaS > remaining && vMid > 0.0f) {
                float dtFinal = remaining / vMid;
                if (dtFinal < 0.001f)
                    dtFinal = 0.001f;
                int msFinal = Math.max(1, Math.round(dtFinal * 1000.0f));
                bucketMs += msFinal;
                bucketSpeedTime += vMid * (msFinal / 1000.0f);

                // Flush the bucket at end of run.
                float bucketSec = bucketMs / 1000.0f;
                float avgMms = (bucketSec > 0.0f) ? (bucketSpeedTime / bucketSec) : 0.0f;
                float thr = throttleForSpeedMms(avgMms, forward, minPct, maxPct);
                thr = clampPct(thr / speedFactorSafe);
                thr = quantizeToSpeedStep(_throttle, thr);
                plan.add(new SpeedSetting(thr, bucketMs, false));
                bucketMs = 0;
                bucketSpeedTime = 0.0f;
                break;
            }

            int ms = Math.max(1, Math.round(stepDt * 1000.0f));
            bucketMs += ms;
            bucketSpeedTime += vMid * (ms / 1000.0f);

            travelled += deltaS;
            v = vNext;

            // Flush the bucket when we reach the minimum command interval or at the end.
            if (bucketMs >= minCmdMs || travelled >= s) {
                float bucketSec = bucketMs / 1000.0f;
                float avgMms = (bucketSec > 0.0f) ? (bucketSpeedTime / bucketSec) : 0.0f;
                float thr = throttleForSpeedMms(avgMms, forward, minPct, maxPct);
                thr = clampPct(thr / speedFactorSafe);
                thr = quantizeToSpeedStep(_throttle, thr);
                plan.add(new SpeedSetting(thr, bucketMs, false));
                bucketMs = 0;
                bucketSpeedTime = 0.0f;
        }

            if (!toMinOnly && v <= 0.0f && travelled < s) {
                break;
        }
        }

        // Tail: end on the target itself, an explicit zero for stop-to-zero, or
        // the minimum reliable setting for approach-to-min, which is then held.
        // The last command of the loop is the mean over its slices, so it is
        // a little above the target.
        int tailMs = Math.max(minCmdMs, internalSliceMs);
        if (!toMinOnly) {
            plan.add(new SpeedSetting(0.0f, tailMs, false));
        } else if (!asBefore) {
            float thrMin = throttleForSpeedMms(vMin, forward, minPct, maxPct);
            thrMin = clampPct(thrMin / speedFactorSafe);
            thrMin = quantizeToSpeedStep(_throttle, thrMin);
            plan.add(new SpeedSetting(thrMin, tailMs, false));
        }
        return plan;
    }

    /** The distance, in mm, a plan may run past where it was to end before it is planned again for momentum. */
    private static final float MOMENTUM_TOLERANCE_MM = 1.0f;

    /** The time step, in seconds, a plan is followed through with the decoder's momentum. */
    private static final float MOMENTUM_SLICE_SECONDS = 0.02f;

    /**
     * Allow for the decoder's momentum in a plan to slow over a distance. A
     * decoder with momentum doesn't follow each command at once: it slows at
     * its own rate, so the loco runs further than the commands alone give,
     * and past where it was to stop. The plan is followed through as the
     * decoder would follow it; if that runs on past the distance, the loco is
     * slowed over a shorter distance instead, the longest for which it comes
     * to its end speed within the distance.
     * <p>
     * How fast the decoder slows is the deceleration the braking test
     * measured, where it has been run; otherwise its CV4 as the roster entry
     * has it, in the decoder's own units. With neither, or with a function
     * that turns the decoder's momentum off turned on, the plan is left as
     * it is.
     *
     * @param startSetting the setting sent, which the decoder is at
     * @return the plan to use
     */
    private java.util.LinkedList<SpeedSetting> allowForDecoderMomentum(java.util.LinkedList<SpeedSetting> plan,
            float startSetting, float v0, float vMin, float s, boolean toMinOnly, boolean forward, float minPct,
            float maxPct, float speedFactorSafe) {
        planSecondsWithDecoder = 0.0f;
        if (momentumTurnedOff()) {
            return plan;
        }
        boolean measured = getBrakingDeceleration(forward, v0) > 0.0f;
        float momentumSeconds = measured ? 0.0f : DecoderMomentumUnits.decelerationSeconds(_re);
        if (!measured && momentumSeconds <= 0.0f) {
            return plan;
        }
        if (runWithDecoder(plan, startSetting, v0, forward, momentumSeconds) <= s + MOMENTUM_TOLERANCE_MM) {
            planSecondsWithDecoder = lastRunSeconds;
            return plan;
        }
        // told at once to stop, or to go at its minimum speed: the least it can run
        java.util.LinkedList<SpeedSetting> best = new java.util.LinkedList<>();
        float end = 0.0f;
        if (toMinOnly) {
            end = quantizeToSpeedStep(_throttle,
                    clampPct(throttleForSpeedMms(vMin, forward, minPct, maxPct) / speedFactorSafe));
        }
        best.add(new SpeedSetting(end, Math.max(getEffectiveMinCommandIntervalMs(), 50), false));
        float least = runWithDecoder(best, startSetting, v0, forward, momentumSeconds);
        planSecondsWithDecoder = lastRunSeconds;
        if (least > s) {
            log.warn("{} can't slow from {} mm/s within {} mm: its decoder's momentum takes it {} mm. "
                    + "Told to slow at once.", _re == null ? "The loco" : _re.getId(), Math.round(v0),
                    Math.round(s), Math.round(least));
            return best;
        }
        float lo = 0.0f;
        float hi = s;
        for (int i = 0; i < 12; i++) {
            float mid = 0.5f * (lo + hi);
            java.util.LinkedList<SpeedSetting> shorter = planSteps(v0, vMin, mid, toMinOnly, forward, minPct, maxPct,
                    speedFactorSafe, false);
            if (runWithDecoder(shorter, startSetting, v0, forward, momentumSeconds) <= s) {
                lo = mid;
                best = shorter;
                planSecondsWithDecoder = lastRunSeconds;
            } else {
                hi = mid;
            }
        }
        log.debug("planned over {} mm in place of {} mm, for the decoder's momentum", lo, s);
        return best;
    }

    // how long the plan last made takes with the decoder's momentum, and the plan last followed through
    private float planSecondsWithDecoder = 0.0f;
    private float lastRunSeconds = 0.0f;

    /**
     * How long the loco takes to come to the end speed of the plan last made
     * to slow it over a distance, by {@link #planStopToZeroOverDistance} and
     * the like or by {@link #changeLocoSpeed}, from when it was started, with its
     * decoder's momentum: longer than the plan's commands take, as the decoder
     * goes on slowing the loco after the last of them.
     *
     * @return the time, seconds; 0 if the decoder's momentum was not allowed
     *         for: none is known, a function that turns it off is on, or the
     *         plan was made as earlier versions made it
     * @since 5.19.4
     */
    public float getPlanSecondsWithDecoder() {
        return planSecondsWithDecoder;
    }

    /**
     * @return true if a function the roster entry says turns the decoder's
     *         momentum off is on
     */
    private boolean momentumTurnedOff() {
        return momentumTurnedOff(_throttle);
    }

    private boolean momentumTurnedOff(DccThrottle t) {
        if (_re == null || t == null) {
            return false;
        }
        for (int fn = 0; fn < t.getFunctions().length; fn++) {
            if (t.getFunction(fn) && _re.getFunctionRoles(fn).contains(FunctionRole.MOMENTUM_OFF)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Follow a plan through as a decoder with momentum would: how far the
     * loco runs before it is at the speed of the plan's last command.
     *
     * @param plan            the commands, each a setting and the time it is
     *                        held
     * @param startSetting    the setting the decoder is at
     * @param startSpeed      the speed the loco is at, mm/s
     * @param forward         the direction
     * @param momentumSeconds the time the decoder takes from full speed to a
     *                        stand; 0 to use the deceleration the braking
     *                        test measured
     * @return the distance, mm
     */
    private float runWithDecoder(java.util.List<SpeedSetting> plan, float startSetting, float startSpeed,
            boolean forward, float momentumSeconds) {
        float[] reached = followWithDecoder(plan, startSetting, startSpeed, forward, momentumSeconds);
        lastRunSeconds = reached[1];
        return reached[0];
    }

    /**
     * Follow a plan through as a decoder with momentum would: how far the
     * loco runs, and how long it takes, before it is at the speed of the
     * plan's last command. A decoder whose momentum isn't known, with no
     * measured deceleration either, is taken to follow each command at once.
     *
     * @param plan            the commands, each a setting and the time it is
     *                        held
     * @param startSetting    the setting the decoder is at
     * @param startSpeed      the speed the loco is at, mm/s
     * @param forward         the direction
     * @param momentumSeconds the time the decoder takes from full speed to a
     *                        stand; 0 to use the deceleration the braking
     *                        test measured
     * @return the distance, mm, and the time, seconds
     */
    private float[] followWithDecoder(java.util.List<SpeedSetting> plan, float startSetting, float startSpeed,
            boolean forward, float momentumSeconds) {
        final float dt = MOMENTUM_SLICE_SECONDS;
        float setting = startSetting;
        float speed = startSpeed;
        float distance = 0.0f;
        float told = startSetting;
        float toldSpeed = startSpeed;
        java.util.Iterator<SpeedSetting> steps = plan.iterator();
        float left = 0.0f; // of the command being held
        // after the last command the decoder goes on slowing to it; no decoder takes ten minutes
        for (int slices = 0; slices < 30_000; slices++) {
            while (left <= 0.0f && steps.hasNext()) {
                SpeedSetting step = steps.next();
                told = step.getSpeedStep();
                toldSpeed = told > 0.0f ? getSpeed(told, forward) : 0.0f;
                left += step.getDuration() / 1000.0f;
            }
            float before = speed;
            if (momentumSeconds > 0.0f) {
                // the decoder's setting falls at its own rate
                setting = setting > told ? Math.max(told, setting - dt / momentumSeconds) : told;
                speed = setting > 0.0f ? getSpeed(setting, forward) : 0.0f;
            } else {
                float deceleration = getBrakingDeceleration(forward, speed);
                speed = (speed > toldSpeed && deceleration > 0.0f)
                        ? Math.max(toldSpeed, speed - deceleration * dt) : toldSpeed;
            }
            if (!steps.hasNext() && speed <= toldSpeed) {
                // at the speed of the last command: the part of this slice it took to get there
                float slowing = before - toldSpeed;
                float part = (slowing > 0.0f && before > speed) ? Math.min(1.0f, slowing / (before - speed)) : 0.0f;
                return new float[]{distance + 0.5f * (before + toldSpeed) * dt * part, (slices + part) * dt};
            }
            distance += 0.5f * (before + speed) * dt;
            left -= dt;
        }
        return new float[]{distance, 30_000 * dt};
    }

    /**
     * Run a plan: its commands are sent to the throttle, each for its time.
     */
    private void runPlan(java.util.LinkedList<SpeedSetting> plan) {
        // Enqueue and kick timer
        synchronized (this) {
            for (SpeedSetting ss : plan) {
                stepQueue.addLast(ss);
                if (profileInTestMode)
                    testSteps.add(ss);
        }
    }
    if (stopTimer == null) {
        setNextStep();
    }
}

    private float distanceRemaining = 0;
    private float distanceTravelled = 0;

    private TreeMap<Integer, SpeedStep> speeds = new TreeMap<>();

    private DccThrottle _throttle;

    private float desiredSpeedStep = -1;

    private float extraDelay = 0.0f;

    private float minReliableOperatingSpeed = 0.0f;

    private float maxOperatingSpeed = 1.0f;

    private NamedBean referenced = null;
    private javax.swing.Timer stopTimer = null;

    // --- Throttle command pacing / quantization ---
    // Default minimum time between speed-setting commands issued by the distance/physics planners.
    // The maintainers have found that sending more frequently than ~2/sec can become inaccurate
    // due to delays through the chain and other concurrent traffic.
    private static final int DEFAULT_MIN_COMMAND_INTERVAL_MS = 500;
    private int minCommandIntervalMs = DEFAULT_MIN_COMMAND_INTERVAL_MS;

    // Track the last speed-setting value actually issued by this class (after quantization).
    // Do not rely on throttle.getSpeedSetting() to reflect what was finally sent to track.
    private float lastIssuedSpeedSetting = -1.0f;

    /**
     * Set the minimum command interval (ms) used by the distance/physics
     * planners. Values {@code <=} 0 revert to the default. Values less than
     * DEFAULT_MIN_COMMAND_INTERVAL_MS are clamped up to the default.
     *
     * @param ms Minimum interval in milliseconds.
     */
    public void setMinCommandIntervalMs(int ms) {
        if (ms <= 0) {
            minCommandIntervalMs = DEFAULT_MIN_COMMAND_INTERVAL_MS;
        } else {
            minCommandIntervalMs = Math.max(ms, DEFAULT_MIN_COMMAND_INTERVAL_MS);
        }
    }

    private int getEffectiveMinCommandIntervalMs() {
        return Math.max(minCommandIntervalMs, DEFAULT_MIN_COMMAND_INTERVAL_MS);
    }

    private static float quantizeToSpeedStep(DccThrottle t, float pct) {
        float v = clampPct(pct);
        if (t == null)
            return v;
        float inc;
        try {
            inc = t.getSpeedIncrement();
        } catch (Throwable ex) {
            inc = 0.0f;
        }
        if (inc <= 0.0f)
            return v;
        // Round to nearest speed step.
        int steps = Math.round(v / inc);
        float q = steps * inc;
        // Ensure any non-zero request is at least one step.
        if (v > 0.0f && q < inc)
            q = inc;
        return clampPct(q);
    }

    private float getEffectiveCurrentSpeedSetting() {
        if (lastIssuedSpeedSetting >= 0.0f) {
            return lastIssuedSpeedSetting;
        }
        if (_throttle != null) {
            return clampPct(_throttle.getSpeedSetting());
        }
        return 0.0f;
    }

    // Distance-based approach-to-min: optional stop-sensor hook (cleared in finishChange()).
    private Sensor approachStopSensor = null;
    private PropertyChangeListener approachStopSensorListener = null;

    private long lastTimeTimerStarted = 0L;

    // how far the steps of the current change have run behind their planned
    // times, still to be made up by cutting later steps short
    private long stepsLateMs = 0L;

    /**
     * reset everything back to default once the change has finished.
     */
    void finishChange() {
        // Remove any approach-stop sensor listener if present.
        if (approachStopSensor != null && approachStopSensorListener != null) {
            try {
                approachStopSensor.removePropertyChangeListener(approachStopSensorListener);
            } catch (Exception ex) {
                log.debug("finishChange: failed to remove approach stop sensor listener", ex);
            }
        }
        approachStopSensor = null;
        approachStopSensorListener = null;
        if (stopTimer != null) {
            stopTimer.stop();
        }
        stopTimer = null;
        _throttle = null;
        distanceRemaining = 0;
        desiredSpeedStep = -1;
        extraDelay = 0.0f;
        minReliableOperatingSpeed = 0.0f;
        maxOperatingSpeed = 1.0f;
        referenced = null;
        lastIssuedSpeedSetting = -1.0f;
        synchronized (this) {
            distanceTravelled = 0;
            stepsLateMs = 0L;
            stepQueue = new LinkedList<>();
        }
        _throttle = null;
    }

    public void setExtraInitialDelay(float eDelay) {
        extraDelay = eDelay;
    }

    public void setMinMaxLimits(float minReliableOperatingSpeed, float maxOperatingSpeed) {
        this.minReliableOperatingSpeed = minReliableOperatingSpeed;
        this.maxOperatingSpeed = maxOperatingSpeed;
        if (minReliableOperatingSpeed > maxOperatingSpeed) {
            log.warn("MaxOperatingSpeed [{}] < minReliableOperatingSpeed [{}] setting Max = Min",
                    minReliableOperatingSpeed, maxOperatingSpeed);
            this.maxOperatingSpeed = this.minReliableOperatingSpeed;
        }
    }

    /**
     * Set min/max throttle limits, optionally enforcing a scale km/h cap. If
     * maxSpeedScaleKmh == 0.0f, the percent maxOperatingSpeed takes precedence
     * (no effect). If maxSpeedScaleKmh {@code >} 0.0f and the direction has
     * profile data, we convert the km/h cap to an equivalent throttle% using
     * the roster profile and the layout scale ratio; the scale cap then
     * replaces the percent cap. The percent cap applies only when
     * maxSpeedScaleKmh == 0.0f or the direction has no profile.
     *
     * @param minReliableOperatingSpeed lowest throttle % the loco reliably
     *                                  moves (0..1)
     * @param maxOperatingSpeed         percent cap (0..1)
     * @param maxSpeedScaleKmh          scale km/h cap; 0.0f means "unused"
     * @param layoutScaleRatio          layout scale ratio (full-scale / model),
     *                                  e.g. 87.0 for HO
     * @param isForward                 direction of travel
     */
    public void setMinMaxLimitsKmh(float minReliableOperatingSpeed,
            float maxOperatingSpeed,
            float maxSpeedScaleKmh,
            float layoutScaleRatio,
            boolean isForward) {
        // Default to the percent cap
        float maxPct = maxOperatingSpeed;

        // If a km/h cap is specified and we have speeds for this direction, convert to throttle%
        boolean dirHasProfile = isForward ? hasForwardSpeeds() : hasReverseSpeeds();
        if (maxSpeedScaleKmh > 0.0f && dirHasProfile) {
            float safeScale = (layoutScaleRatio <= 0.0f) ? 1.0f : layoutScaleRatio;
            // Convert full-scale km/h -> model km/h -> model mm/s
            float modelKmh = maxSpeedScaleKmh / safeScale;
            float targetMms = modelKmh * 277.7778f; // 1 km/h = 277.7778 mm/s

            float thrCapPct = getThrottleSetting(targetMms, isForward);
            if (thrCapPct > 0.0f) {
                maxPct = thrCapPct;
            }
        }

        // Apply computed limits
        this.minReliableOperatingSpeed = minReliableOperatingSpeed;
        this.maxOperatingSpeed = maxPct;

        // Guard: if min > max, clamp max to min (preserves previous method semantics)
        if (this.minReliableOperatingSpeed > this.maxOperatingSpeed) {
            log.warn("MaxOperatingSpeed [{}] < minReliableOperatingSpeed [{}]; setting Max = Min",
                    this.maxOperatingSpeed, this.minReliableOperatingSpeed);
            this.maxOperatingSpeed = this.minReliableOperatingSpeed;
        }
    }

    /**
     * Get the maximum operating speed as a percentage of throttle (0..1).
     *
     * @return maximum throttle percentage.
     */
    public float getMaxOperatingSpeed() {
        return maxOperatingSpeed;
    }

    /**
     * Set speed of a throttle.
     *
     * @param t     the throttle to set
     * @param blk   the block used for length details
     * @param speed the speed to set
     */
    public void changeLocoSpeed(DccThrottle t, Block blk, float speed) {
        if (blk == referenced && Float.compare(speed, desiredSpeedStep) == 0) {
            //log.debug("Already setting to desired speed step for this block");
            return;
        }
        float blockLength = blk.getLengthMm();
        if (blk == referenced) {
            distanceRemaining = distanceRemaining - getDistanceTravelled(_throttle.getIsForward(), _throttle.getSpeedSetting(), ((float) (System.nanoTime() - lastTimeTimerStarted) / 1000000000));
            blockLength = distanceRemaining;
            //Not entirely reliable at this stage as the loco could still be running and not completed the calculation of the distance, this could result in an over run
            log.debug("Block passed is the same as we are currently processing");
        } else {
            referenced = blk;
        }
        changeLocoSpeed(t, blockLength, speed);
    }

    /**
     * Set speed of a throttle.
     *
     * @param t     the throttle to set
     * @param sec   the section used for length details
     * @param speed the speed to set
     * @param usePercentage the percentage of the block to be used for stopping
     */
    @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value = "FE_FLOATING_POINT_EQUALITY",
        justification = "OK to compare floats, as even tiny differences should trigger update")
    public void changeLocoSpeed(DccThrottle t, Section sec, float speed, float usePercentage) {
        if (sec == referenced && speed == desiredSpeedStep) {
            log.debug("Already setting to desired speed step for this Section");
            return;
        }
        float sectionLength = sec.getActualLength() * usePercentage;
        if (sec == referenced) {
            distanceRemaining = distanceRemaining - getDistanceTravelled(_throttle.getIsForward(), _throttle.getSpeedSetting(), ((float) (System.nanoTime() - lastTimeTimerStarted) / 1000000000));
            sectionLength = distanceRemaining;
            //Not entirely reliable at this stage as the loco could still be running and not completed the calculation of the distance, this could result in an over run
            log.debug("Block passed is the same as we are currently processing");
        } else {
            referenced = sec;
        }
        changeLocoSpeed(t, sectionLength, speed);
    }

    /**
     * Set speed of a throttle.
     *
     * @param t     the throttle to set
     * @param blk   the block used for length details
     * @param speed the speed to set
     * @param usePercentage the percentage of the block to be used for stopping
     */
    @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value = "FE_FLOATING_POINT_EQUALITY",
        justification = "OK to compare floats, as even tiny differences should trigger update")
    public void changeLocoSpeed(DccThrottle t, Block blk, float speed, float usePercentage) {
        if (blk == referenced && speed == desiredSpeedStep) {
            //if(log.isDebugEnabled()) log.debug("Already setting to desired speed step for this block");
            return;
        }
        float blockLength = blk.getLengthMm() * usePercentage;
        if (blk == referenced) {
            distanceRemaining = distanceRemaining - getDistanceTravelled(_throttle.getIsForward(), _throttle.getSpeedSetting(), ((float) (System.nanoTime() - lastTimeTimerStarted) / 1000000000));
            blockLength = distanceRemaining;
            //Not entirely reliable at this stage as the loco could still be running and not completed the calculation of the distance, this could result in an over run
            log.debug("Block passed is the same as we are currently processing");
        } else {
            referenced = blk;
        }
        changeLocoSpeed(t, blockLength, speed);

    }

    /**
     * Set speed of a throttle to a speeed set by a float, using the section for
     * the length details
     * Set speed of a throttle.
     *
     * @param t     the throttle to set
     * @param sec   the section used for length details
     * @param speed the speed to set
     */
    //@TODO if a section contains multiple blocks then we could calibrate the change of speed based upon the block status change.
    public void changeLocoSpeed(DccThrottle t, Section sec, float speed) {
        if (sec == referenced && Float.compare(speed, desiredSpeedStep) == 0) {
            log.debug("Already setting to desired speed step for this section");
            return;
        }
        float sectionLength = sec.getActualLength();
        log.debug("call to change speed via section {}", sec.getDisplayName());
        if (sec == referenced) {
            distanceRemaining = distanceRemaining - getDistanceTravelled(_throttle.getIsForward(), _throttle.getSpeedSetting(), ((float) (System.nanoTime() - lastTimeTimerStarted) / 1000000000));
            sectionLength = distanceRemaining;
        } else {
            referenced = sec;
        }

        changeLocoSpeed(t, sectionLength, speed);
    }

    /**
     * Set speed of a throttle.
     *
     * @param t        the throttle to set
     * @param distance the distance in meters
     * @param requestedSpeed    the speed to set
     */
    public void changeLocoSpeed(DccThrottle t, float distance, float requestedSpeed) {
        planSecondsWithDecoder = 0.0f;
        float speed = 0.0f;
        log.debug("Call to change speed over specific distance: speed {} distance {}", requestedSpeed, distance);
        if (requestedSpeed  > maxOperatingSpeed) {
            speed = maxOperatingSpeed;
        } else {
            speed = requestedSpeed;
        }
        if (Float.compare(speed, desiredSpeedStep) == 0) {
            // This requires no checks for min/max.
            log.debug("Already setting to desired speed step");
            return;
        }
        log.debug("public change speed step by float {}", speed);
        log.debug("Desired Speed Step {} asked for {}", desiredSpeedStep, speed);

        if (stopTimer != null) {
            log.debug("stop timer valid so will cancel");
            cancelSpeedChange();
        }
        _throttle = t;
        desiredSpeedStep = speed;

        log.debug("Speed current {} required {} ",
                _throttle.getSpeedSetting(), speed);
        if (_throttle.getSpeedSetting() < speed) {
            log.debug("Going for acceleration");
        } else {
            log.debug("Going for deceleration");
        }

        float adjSpeed = speed;
        boolean andStop = false;
        if (speed <= 0.0) {
            andStop = true;
        }
        if (speed < minReliableOperatingSpeed) {
            adjSpeed = minReliableOperatingSpeed;
        }
        log.debug("Speed[{}] adjSpeed[{}] MinSpeed[{}]",
                speed,adjSpeed, minReliableOperatingSpeed);

        if (!andStop
                && (Float.compare(adjSpeed, t.getSpeedSetting()) == 0
                    || (Math.round(adjSpeed/t.getSpeedIncrement()) ==
                            Math.round(t.getSpeedSetting()/t.getSpeedIncrement())))) {
            log.debug("Throttle and request speed setting are the same {} {} so will quit", speed, t.getSpeedSetting());
            //Already at correct speed setting
            finishChange();
            return;
        }
        calculateStepDetails(adjSpeed, distance, andStop);
    }

    private List<SpeedSetting> testSteps = new ArrayList<>();
    private boolean profileInTestMode = false;

    void calculateStepDetails(float speedStep, float distance, boolean andStop) {

        float stepIncrement = _throttle.getSpeedIncrement();
        log.debug("Desired Speed Step {} asked for {}", desiredSpeedStep, speedStep);
        desiredSpeedStep = speedStep;
        log.debug("calculated current step {} required {} current {} increment {}", _throttle.getSpeedSetting(), speedStep, _throttle.getSpeedSetting(), stepIncrement);
        boolean increaseSpeed = false;
        if (_throttle.getSpeedSetting() < speedStep) {
            increaseSpeed = true;
            log.debug("Going for acceleration");
        } else {
            log.debug("Going for deceleration");
        }

        if (distance <= 0) {
            log.debug("Distance is less than 0 {}", distance);
            _throttle.setSpeedSetting(speedStep);
            finishChange();
            return;
        }

        float calculatedDistance = distance;

        if (stopTimer != null) {
            stopTimer.stop();
            distanceRemaining = distance;
        } else {
            calculatedDistance = calculateInitialOverRun(distance);
            distanceRemaining = calculatedDistance;
        }
        if (distanceRemaining < 0.0f) {
            if (andStop) {
                _throttle.setSpeedSetting(0.0f);
            } else {
                _throttle.setSpeedSetting(speedStep);
            }
            log.warn("There is insufficient distance [{}] after adjustments, setting speed immediately", distanceRemaining);
            return;
        }

        if (!increaseSpeed) {
            calculatedDistance = allowForDecoderMomentum(speedStep, calculatedDistance, andStop);
            if (calculatedDistance <= 0.0f) {
                // told at once: the least it can run
                queueStep(null, true, new SpeedSetting(andStop ? 0.0f : quantizeToSpeedStep(_throttle, speedStep),
                        10, andStop));
                startSteps(null);
                return;
            }
        }
        stepsOver(calculatedDistance, andStop, increaseSpeed, null);
    }

    /**
     * The steps that change a loco's speed over a distance, each held for
     * the time it takes to run its share of the distance, if the loco
     * followed each at once.
     *
     * @param calculatedDistance the distance, mm
     * @param andStop            true to end at a stand
     * @param increaseSpeed      true if the change is a rise in speed
     * @param into               null to queue the steps and start them;
     *                           otherwise the list the steps are put in,
     *                           with nothing sent to the throttle
     */
    private void stepsOver(float calculatedDistance, boolean andStop, boolean increaseSpeed,
            java.util.List<SpeedSetting> into) {
        float stepIncrement = _throttle.getSpeedIncrement();
        // Plan in the speed steps the loco is sent, not the settings asked for:
        // a setting between two steps is sent as the nearest, so a plan from it
        // reckons each step's distance at a speed the loco doesn't run at.
        final float targetStep = quantizeToSpeedStep(_throttle, desiredSpeedStep);
        float calculatingStep = quantizeToSpeedStep(_throttle, _throttle.getSpeedSetting());
        if (increaseSpeed) {
            float minStep = quantizeToSpeedStep(_throttle, minReliableOperatingSpeed);
            if (calculatingStep < minStep) {
                calculatingStep = minStep;
            }
        }

        float endspd = 0;
        if (calculatingStep != 0.0 && targetStep > 0) { // current speed
            if (_throttle.getIsForward()) {
                endspd = getForwardSpeed(targetStep);
            } else {
                endspd = getReverseSpeed(targetStep);
            }
        } else if (targetStep != 0.0) {
            if (_throttle.getIsForward()) {
                endspd = getForwardSpeed(targetStep);
            } else {
                endspd = getReverseSpeed(targetStep);
            }
        }

        boolean calculated = false;
        while (!calculated) {
            float spd = 0;
            if (calculatingStep != 0.0) { // current speed
                if (_throttle.getIsForward()) {
                    spd = getForwardSpeed(calculatingStep);
                } else {
                    spd = getReverseSpeed(calculatingStep);
                }
            }

            log.debug("end spd {} spd {}", endspd, spd);
            double avgSpeed = Math.abs((endspd + spd) * 0.5);
            log.debug("avg Speed {}", avgSpeed);

            double time = (calculatedDistance / avgSpeed); //in seconds
            time = time * 1000; //covert it to milli seconds
            float speeddiff = calculatingStep - targetStep;
            if (increaseSpeed) {
                speeddiff =  targetStep - calculatingStep;
            }
            float noSteps = speeddiff / stepIncrement;
            log.debug("Speed diff {} number of Steps {} step increment {}", speeddiff, noSteps, stepIncrement);

            int timePerStep = (int) (time / noSteps);
            if (timePerStep < 0) {
                if (into == null) {
                    log.error("Time per speed went to zero or below, setting finale speed immediatly.");
                }
                if (_throttle != null) {
                    queueStep(into, calculated, new SpeedSetting(desiredSpeedStep, 10, andStop));
                    startSteps(into);
                }
                break;
            }
            float calculatedStepInc = stepIncrement;
            boolean lastStep = false;
            if (Math.abs(speeddiff) > (stepIncrement * 2)) {
                //We do not get reliable time results if the duration per speed step is less than 500ms
                //therefore we calculate how many speed steps will fit in to 750ms.
                if (timePerStep <= 500 && timePerStep > 0) {
                    float newTime = 750.0f;
                    float tmp =(float) Math.floor(newTime / timePerStep);
                    // To avoid the lack of a stub ensure resultant speed is less than final speed by at least a step.
                    if (increaseSpeed) {
                        while (targetStep - ( calculatingStep + (stepIncrement * tmp)) <= stepIncrement) {
                            tmp = tmp - 1;
                        }

                        if (tmp > 0 && calculatedDistance - getDistanceTravelled(_throttle.getIsForward(),
                                    calculatingStep + (stepIncrement * tmp),
                                    ((float) (newTime / 1000.0))) > 0) {
                            calculatedStepInc = stepIncrement * tmp;
                            timePerStep = (int)newTime;
                        }
                    } else {
                        while (calculatingStep - (stepIncrement * tmp) - targetStep <= stepIncrement) {
                            tmp = tmp - 1;
                        }
                        if ( tmp > 0 && (calculatedDistance
                                - getDistanceTravelled(_throttle.getIsForward(),
                                        calculatingStep - (stepIncrement * tmp),
                                        ((float) (newTime / 1000.0)))) > 0) {
                            calculatedStepInc = stepIncrement * tmp;
                            timePerStep = (int)newTime;
                        }
                    }
                    log.debug("time per step was {} no of increments in 750 ms is {} new step increment in {}", timePerStep, tmp, calculatedStepInc);
                }
            } else {
                // last bit calculate duration from distance remaining
                if (increaseSpeed && calculatingStep == 0) {
                    calculatingStep+=calculatedStepInc;
                }
                timePerStep = Math.round(calculatedDistance/getSpeed(calculatingStep,_throttle.getIsForward())*1000);
                if (!increaseSpeed) {
                    calculatedStepInc = calculatingStep - targetStep;
                } else {
                    calculatedStepInc = targetStep - calculatingStep ;
                }
                lastStep=true;
            }
            calculatedStepInc=Math.abs(calculatedStepInc);
            log.debug("per interval {}, increase {} lastStep {}", timePerStep, increaseSpeed,lastStep);
            //Calculate the new speed setting
            if (increaseSpeed) {
                //if (calculatingStep + calculatedStepInc == desiredSpeedStep) {
                if (lastStep) {
                    SpeedSetting ss = new SpeedSetting(calculatingStep, timePerStep, andStop);
                    queueStep(into, calculated, ss);
                    calculated = true;
                    if (!andStop) { calculatingStep = desiredSpeedStep;timePerStep=2;}
                    else {
                        calculatingStep = 0.0f;timePerStep=2;
                    }
                    ss = new SpeedSetting(calculatingStep, timePerStep, andStop);
                    queueStep(into, calculated, ss);
                    if (stopTimer == null) {
                        startSteps(into);
                    }
                    break;
                }
                calculatingStep = calculatingStep + calculatedStepInc;
            } else {
                if (lastStep) {
                    SpeedSetting ss = new SpeedSetting(calculatingStep, timePerStep, andStop);
                    queueStep(into, calculated, ss);
                    calculated = true;
                    if (!andStop) { calculatingStep = desiredSpeedStep;timePerStep=2;}
                    else {
                        calculatingStep = 0.0f;timePerStep=2;
                    }
                    ss = new SpeedSetting(calculatingStep, timePerStep, andStop);
                    queueStep(into, calculated, ss);
                    if (stopTimer == null) { //If this is the first time round then kick off the speed change
                        startSteps(into);
                    }
                    break;
                }
                calculatingStep = calculatingStep - calculatedStepInc;
            }
            SpeedSetting ss = new SpeedSetting(calculatingStep, timePerStep, andStop);
            queueStep(into, calculated, ss);
            if (stopTimer == null) { //If this is the first time round then kick off the speed change
                startSteps(into);
            }
            if (calculated) {
               if (andStop) {
                   ss = new SpeedSetting(0.0f, 10, andStop);
               } else {
                   ss = new SpeedSetting(desiredSpeedStep, 10, andStop);
               }
               queueStep(into, calculated, ss);            }
            // The throttle can disappear during a stop situation
            if (_throttle != null) {
                calculatedDistance = calculatedDistance - getDistanceTravelled(_throttle.getIsForward(), calculatingStep, ((float) (timePerStep / 1000.0)));
            } else {
                log.warn("Throttle destroyed before zero length[{}] remaining.",calculatedDistance);
                calculatedDistance = 0;
            }

            if (calculatedDistance <= 0 && !calculated) {
                if (into == null) {
                    log.warn("distance remaining is now 0, but we have not reached desired speed setting {} v {}", desiredSpeedStep, calculatingStep);
                }
                calculated = true;
            }
        }
    }

    /**
     * Queue a step, or put it in a list.
     */
    private void queueStep(java.util.List<SpeedSetting> into, boolean calculated, SpeedSetting ss) {
        if (into == null) {
            addSpeedStepItem(calculated, ss);
            return;
        }
        into.add(ss);
        if (ss.andStop && calculated) {
            into.add(new SpeedSetting(0.0f, 0, ss.andStop));
        }
    }

    /**
     * Send the first queued step, unless the steps are only being put in a list.
     */
    private void startSteps(java.util.List<SpeedSetting> into) {
        if (into == null) {
            setNextStep();
        }
    }

    /**
     * Allow for the decoder's momentum when slowing a loco by steps over a
     * distance, as {@link #planDistanceSchedule} does when it slows a loco
     * over a distance: the steps are followed through as the decoder would
     * follow them, and if the loco would run on past the distance, the
     * distance planned over is the longest for which it reaches its end speed
     * within the distance.
     *
     * @param speedStep the setting to end at
     * @param distance  the distance, mm
     * @param andStop   true to end at a stand
     * @return the distance to plan the steps over, mm; 0 or less to send the
     *         end setting at once
     */
    private float allowForDecoderMomentum(float speedStep, float distance, boolean andStop) {
        if (_throttle == null || momentumTurnedOff()) {
            return distance;
        }
        boolean forward = _throttle.getIsForward();
        float startSetting = quantizeToSpeedStep(_throttle, _throttle.getSpeedSetting());
        float v0 = startSetting > 0.0f ? getSpeed(startSetting, forward) : 0.0f;
        if (v0 <= 0.0f) {
            return distance;
        }
        boolean measured = getBrakingDeceleration(forward, v0) > 0.0f;
        float momentumSeconds = measured ? 0.0f : DecoderMomentumUnits.decelerationSeconds(_re);
        if (!measured && momentumSeconds <= 0.0f) {
            return distance;
        }
        java.util.List<SpeedSetting> steps = new java.util.ArrayList<>();
        stepsOver(distance, andStop, false, steps);
        if (runWithDecoder(steps, startSetting, v0, forward, momentumSeconds) <= distance + MOMENTUM_TOLERANCE_MM) {
            planSecondsWithDecoder = lastRunSeconds;
            return distance;
        }
        java.util.List<SpeedSetting> atOnce = java.util.Collections.singletonList(
                new SpeedSetting(andStop ? 0.0f : quantizeToSpeedStep(_throttle, speedStep), 10, andStop));
        float least = runWithDecoder(atOnce, startSetting, v0, forward, momentumSeconds);
        planSecondsWithDecoder = lastRunSeconds;
        if (least > distance) {
            log.warn("{} can't slow from {} mm/s within {} mm: its decoder's momentum takes it {} mm. "
                    + "Told to slow at once.", _re == null ? "The loco" : _re.getId(), Math.round(v0),
                    Math.round(distance), Math.round(least));
            return 0.0f;
        }
        float lo = 0.0f;
        float hi = distance;
        for (int i = 0; i < 12; i++) {
            float mid = 0.5f * (lo + hi);
            steps = new java.util.ArrayList<>();
            stepsOver(mid, andStop, false, steps);
            if (runWithDecoder(steps, startSetting, v0, forward, momentumSeconds) <= distance) {
                lo = mid;
                planSecondsWithDecoder = lastRunSeconds;
            } else {
                hi = mid;
            }
        }
        log.debug("planned the steps over {} mm in place of {} mm, for the decoder's momentum", lo, distance);
        return lo;
    }

    private void addSpeedStepItem(Boolean calculated, SpeedSetting ss) {
        synchronized (this) {
            stepQueue.addLast(ss);
            if (profileInTestMode) {
                testSteps.add(ss);
            }
            if (ss.andStop && calculated) {
                ss = new SpeedSetting( 0.0f, 0, ss.andStop);
                stepQueue.addLast(ss);
                if (profileInTestMode) {
                    testSteps.add(ss);
                }
            }
        }
    }

    //The bit with the distance is not used
    float calculateInitialOverRun(float distance) {
        log.debug("Stop timer not configured so will add overrun {}", distance);
        float speedSent = quantizeToSpeedStep(_throttle, _throttle.getSpeedSetting());
        if (_throttle.getIsForward()) {
            float extraAsDouble = (getOverRunTimeForward() + extraDelay) / 1000;
            if (log.isDebugEnabled()) {
                log.debug("Over run time to remove (Forward) {} {}", getOverRunTimeForward(), extraAsDouble);
            }
            float olddistance = getDistanceTravelled(true, speedSent, extraAsDouble);
            distance = distance - olddistance;
            //time = time-getOverRunTimeForward();
            //time = time-(extraAsDouble*1000);
        } else {
            float extraAsDouble = (getOverRunTimeReverse() + extraDelay) / 1000;
            if (log.isDebugEnabled()) {
                log.debug("Over run time to remove (Reverse) {} {}", getOverRunTimeReverse(), extraAsDouble);
            }
            float olddistance = getDistanceTravelled(false, speedSent, extraAsDouble);
            distance = distance - olddistance;
            //time = time-getOverRunTimeReverse();
            //time = time-(extraAsDouble*1000);
        }
        log.debug("Distance remaining {}", distance);
        //log.debug("Time after overrun removed " + time);
        return distance;

    }

    /**
     * This method is called to cancel the existing change in speed.
     */
    public void cancelSpeedChange() {
        if (stopTimer != null && stopTimer.isRunning()) {
            stopTimer.stop();
        }
        finishChange();
    }

    synchronized void setNextStep() {
        //if (profileInTestMode) {
        //    return;
        //}
        if (stepQueue.isEmpty()) {
            log.debug("No more results");
            finishChange();
            return;
        }
        SpeedSetting ss = stepQueue.getFirst();
        if (ss.getDuration() == 0) {
            if (ss.getAndStop()) {
                _throttle.setSpeedSetting(0.0f);
            } else {
                _throttle.setSpeedSetting(desiredSpeedStep);
            }
            finishChange();
            return;
        }
        long now = System.nanoTime();
        if (stopTimer != null) {
            // Reduce the distanceRemaining by the distance travelled in the
            // step just finished. The step lasted from when its timer started
            // until now: the timer runs on the GUI thread, so it can fire
            // late when that thread is busy, and the train runs at the old
            // speed for the extra time too.
            long stepMs = (now - lastTimeTimerStarted) / 1_000_000L;
            float distanceTravelledThisStep = getDistanceTravelled(_throttle.getIsForward(),
                    getEffectiveCurrentSpeedSetting(), stepMs / 1000.0f);
            distanceTravelled = distanceTravelled + distanceTravelledThisStep;
            distanceRemaining = distanceRemaining - distanceTravelledThisStep;
            // and catch up: later steps are cut short by as much as the steps
            // so far have run late, so the schedule ends when it was planned to
            stepsLateMs = Math.max(0L, stepsLateMs + stepMs - stopTimer.getDelay());
        }
        stepQueue.removeFirst();
        lastIssuedSpeedSetting = ss.getSpeedStep();
        _throttle.setSpeedSetting(lastIssuedSpeedSetting);
        int duration = (int) Math.max(1L, ss.getDuration() - stepsLateMs);
        stepsLateMs -= ss.getDuration() - duration;
        stopTimer = new javax.swing.Timer(duration, (java.awt.event.ActionEvent e) -> {
            setNextStep();
        });
        stopTimer.setRepeats(false);
        lastTimeTimerStarted = now;
        stopTimer.start();

    }

    private LinkedList<SpeedSetting> stepQueue = new LinkedList<>();

    public static class SpeedSetting {

        private float step = 0.0f;
        private int duration = 0;
        private boolean andStop;

        public SpeedSetting(float step, int duration, boolean andStop) {
            log.debug("Adding step {} duration {} andStop{}", step, duration, andStop);
            this.step = step;
            this.duration = duration;
            this.andStop = andStop;
        }

        public float getSpeedStep() {
            return step;
        }

        public int getDuration() {
            return duration;
        }

        public boolean getAndStop() {
            return andStop;
        }
    }

    /*
     * The follow deals with the storage and loading of the speed profile for a roster entry.
     */
    public void store(Element e) {
        Element d = new Element("speedprofile");
        d.addContent(new Element("overRunTimeForward").addContent(Float.toString(getOverRunTimeForward())));
        d.addContent(new Element("overRunTimeReverse").addContent(Float.toString(getOverRunTimeReverse())));
        Element s = new Element("speeds");
        speeds.keySet().stream().forEachOrdered( i -> {
            Element ss = new Element("speed");
            ss.addContent(new Element("step").addContent(Integer.toString(i)));
            ss.addContent(new Element("forward").addContent(Float.toString(speeds.get(i).getForwardSpeed())));
            ss.addContent(new Element("reverse").addContent(Float.toString(speeds.get(i).getReverseSpeed())));
            s.addContent(ss);
        });
        d.addContent(s);
        // only when measured, so that profiles without a braking test are stored as before
        if (brakingForward > 0.0f || brakingReverse > 0.0f) {
            Element b = new Element("braking");
            b.addContent(new Element("forward").addContent(Float.toString(brakingForward)));
            b.addContent(new Element("reverse").addContent(Float.toString(brakingReverse)));
            d.addContent(b);
        }
        if (!brakingBySpeedForward.isEmpty() || !brakingBySpeedReverse.isEmpty()) {
            Element bs = new Element("brakingBySpeed");
            bs.addContent(brakingPoints("forward", brakingBySpeedForward));
            bs.addContent(brakingPoints("reverse", brakingBySpeedReverse));
            d.addContent(bs);
        }
        // only when set, so that profiles without one are stored as before
        if (startDelayForward > 0.0f || startDelayReverse > 0.0f) {
            Element sd = new Element("startDelay");
            sd.addContent(new Element("forward").addContent(Float.toString(startDelayForward)));
            sd.addContent(new Element("reverse").addContent(Float.toString(startDelayReverse)));
            d.addContent(sd);
        }
        if (decoderStopForward > 0.0f || decoderStopReverse > 0.0f) {
            Element ds = new Element("decoderStopDistance");
            ds.addContent(new Element("forward").addContent(Float.toString(decoderStopForward)));
            ds.addContent(new Element("reverse").addContent(Float.toString(decoderStopReverse)));
            d.addContent(ds);
        }
        e.addContent(d);
    }

    private static Element brakingPoints(String name, SortedMap<Float, Float> map) {
        Element el = new Element(name);
        map.forEach((s, a) -> el.addContent(new Element("point")
                .setAttribute("speed", Float.toString(s))
                .setAttribute("deceleration", Float.toString(a))));
        return el;
    }

    private static Map<Float, Float> readBrakingPoints(Element el) {
        Map<Float, Float> map = new TreeMap<>();
        if (el != null) {
            for (Element p : el.getChildren("point")) {
                map.put(Float.valueOf(p.getAttributeValue("speed")), Float.valueOf(p.getAttributeValue("deceleration")));
            }
        }
        return map;
    }

    public void load(Element e) {
        Element braking = e.getChild("braking");
        if (braking != null && braking.getChildText("forward") != null && braking.getChildText("reverse") != null) {
            try {
                setBrakingDeceleration(true, Float.parseFloat(braking.getChildText("forward")));
                setBrakingDeceleration(false, Float.parseFloat(braking.getChildText("reverse")));
            } catch (NumberFormatException ex) {
                log.error("Braking not loaded for {}", _re == null ? "" : _re.getId());
            }
        }
        Element brakingBySpeed = e.getChild("brakingBySpeed");
        if (brakingBySpeed != null) {
            try {
                setBrakingBySpeed(true, readBrakingPoints(brakingBySpeed.getChild("forward")));
                setBrakingBySpeed(false, readBrakingPoints(brakingBySpeed.getChild("reverse")));
            } catch (NumberFormatException ex) {
                log.error("Braking by speed not loaded for {}", _re == null ? "" : _re.getId());
            }
        }
        Element startDelay = e.getChild("startDelay");
        if (startDelay != null && startDelay.getChildText("forward") != null
                && startDelay.getChildText("reverse") != null) {
            try {
                setStartDelay(true, Float.parseFloat(startDelay.getChildText("forward")));
                setStartDelay(false, Float.parseFloat(startDelay.getChildText("reverse")));
            } catch (NumberFormatException ex) {
                log.error("Start delay not loaded for {}", _re == null ? "" : _re.getId());
            }
        }
        Element decoderStop = e.getChild("decoderStopDistance");
        if (decoderStop != null && decoderStop.getChildText("forward") != null
                && decoderStop.getChildText("reverse") != null) {
            try {
                setDecoderStopDistance(true, Float.parseFloat(decoderStop.getChildText("forward")));
                setDecoderStopDistance(false, Float.parseFloat(decoderStop.getChildText("reverse")));
            } catch (NumberFormatException ex) {
                log.error("Decoder stop distance not loaded for {}", _re == null ? "" : _re.getId());
            }
        }
        try {
            setOverRunTimeForward(Float.parseFloat(e.getChild("overRunTimeForward").getText()));
        } catch (NumberFormatException ex) {
            log.error("Over run Error For {}", _re.getId());
        }
        try {
            setOverRunTimeReverse(Float.parseFloat(e.getChild("overRunTimeReverse").getText()));
        } catch (NumberFormatException ex) {
            log.error("Over Run Error Rev {}", _re.getId());
        }
        e.getChild("speeds").getChildren("speed").forEach( spd -> {
            try {
                String step = spd.getChild("step").getText();
                String forward = spd.getChild("forward").getText();
                String reverse = spd.getChild("reverse").getText();
                float forwardSpeed = Float.parseFloat(forward);
                if (forwardSpeed > 0.0f) {
                    _hasForwardSpeeds = true;
                }
                float reverseSpeed = Float.parseFloat(reverse);
                if (reverseSpeed > 0.0f) {
                    _hasReverseSpeeds = true;
                }
                setSpeed(Integer.parseInt(step), forwardSpeed, reverseSpeed);
            } catch (NumberFormatException ex) {
                log.error("Not loaded {}", ex.getMessage());
            }
        });
    }

    public static class SpeedStep {

        private float forward = 0.0f;
        private float reverse = 0.0f;

        /**
         * Create a new SpeedStep, Reverse and Forward speeds are 0.
         */
        public SpeedStep() {
        }

        /**
         * Set the Forward speed for the step.
         * @param speed the forward speed for the Step.
         */
        public void setForwardSpeed(float speed) {
            forward = speed;
        }

        /**
         * Set the Reverse speed for the step.
         * @param speed the reverse speed for the Step.
         */
        public void setReverseSpeed(float speed) {
            reverse = speed;
        }

        /**
         * Get the Forward Speed for the Step.
         * @return the forward speed.
         */
        public float getForwardSpeed() {
            return forward;
        }

        /**
         * Get the Reverse Speed for the Step.
         * @return the reverse speed.
         */
        public float getReverseSpeed() {
            return reverse;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (obj == null || getClass() != obj.getClass()) {
                return false;
            }
            SpeedStep ss = (SpeedStep) obj;
            return Float.compare(ss.getForwardSpeed(), forward) == 0
                && Float.compare(ss.getReverseSpeed(), reverse) == 0;
        }

            @Override
            public int hashCode() {
                int result = 17;
                result = 31 * result + Float.floatToIntBits(forward);
                result = 31 * result + Float.floatToIntBits(reverse);
                return result;
        }

    }

    /**
     * Get the number of SpeedSteps.
     * If there are too few SpeedSteps, it may be difficult to get reasonable
     * distances and speeds over a large range of throttle settings.
     * @return the number of Speed Steps in the profile.
     */
    public int getProfileSize() {
        return speeds.size();
    }

    public TreeMap<Integer, SpeedStep> getProfileSpeeds() {
        return speeds;
    }

    /**
     * Get the throttle setting to achieve a track speed
     *
     * @param speed     desired track speed in mm/sec
     * @param isForward direction
     * @return throttle setting
     */
    public float getThrottleSetting(float speed, boolean isForward) {
        if ((isForward && !_hasForwardSpeeds) || (!isForward && !_hasReverseSpeeds)) {
            return 0.0f;
        }
        int slowerKey = 0;
        float slowerValue = 0;
        float fasterKey;
        float fasterValue;
        Entry<Integer, SpeedStep> entry = speeds.firstEntry();
        if (entry == null) {
            log.warn("There is no speedprofile entries for [{}]", this.getRosterEntry().getId());
            return (0.0f);
        }
        // search through table until end or the entry is greater than
        // what we are looking for. This leaves the previous lower value in key. and slower
        // Note there may be zero values interspersed in the tree
        if (isForward) {
            fasterKey = entry.getKey();
            fasterValue = entry.getValue().getForwardSpeed();
            while (entry != null && entry.getValue().getForwardSpeed() < speed) {
                slowerKey = entry.getKey();
                float value = entry.getValue().getForwardSpeed();
                if (value > 0.0f) {
                    slowerValue = value;
                }
                entry = speeds.higherEntry(slowerKey);
                if (entry != null) {
                    fasterKey = entry.getKey();
                    value = entry.getValue().getForwardSpeed();
                    if (value > 0.0f) {
                        fasterValue = value;
                    }
                }
            }
        } else {
            fasterKey = entry.getKey();
            fasterValue = entry.getValue().getReverseSpeed();
            while (entry != null && entry.getValue().getReverseSpeed() < speed) {
                slowerKey = entry.getKey();
                float value = entry.getValue().getReverseSpeed();
                if (value > 0.0f) {
                    slowerValue = value;
                }
                entry = speeds.higherEntry(slowerKey);
                if (entry != null) {
                    fasterKey = entry.getKey();
                    value = entry.getValue().getReverseSpeed();
                    if (value > 0.0f) {
                        fasterValue = value;
                    }
                }
            }
        }
        log.trace("slowerKey={}, slowerValue={} fasterKey={} fasterValue={} for speed={}",
                slowerKey, slowerValue, fasterKey, fasterValue, speed);
        if (entry == null) {
            // faster does not exists use slower...
            if (slowerValue <= 0.0f) { // neither does slower
                return (0.0f);
            }

            // extrapolate
            float key = slowerKey * speed / slowerValue;
            if (key < 1000.0f) {
                return key / 1000.0f;
            } else {
                return 1.0f;
            }
        }
        if (Float.compare(slowerValue, speed) == 0 || fasterValue <= slowerValue) {
            return slowerKey / 1000.0f;
        }
        if (slowerValue <= 0.0f) {  // no entry had a slower speed, therefore key is invalid
            slowerKey = 0;
            if (fasterValue <= 0.0f) {  // neither is there a faster speed
                return (0.0f);
            }
        }
        // we need to interpolate
        float ratio = (speed - slowerValue) / (fasterValue - slowerValue);
        return (slowerKey + ((fasterKey - slowerKey) * ratio)) / 1000.0f;
    }

    /**
     * Get track speed in millimeters per second from throttle setting
     *
     * @param speedStep  throttle setting
     * @param isForward  direction
     * @return track speed
     */
    public float getSpeed(float speedStep, boolean isForward) {
        if (speedStep < 0.00001f) {
            return 0.0f;
        }
        float speed;
        if (isForward) {
            speed = getForwardSpeed(speedStep);
        } else {
            speed = getReverseSpeed(speedStep);
        }
        return speed;
    }

    /**
     * Physics-based acceleration to a target throttle percent (0..1). Builds
     * and runs a throttle/time schedule using this profile's
     * stepQueue/stopTimer.
     *
     * @param t                      The DccThrottle to drive (must not be null)
     * @param targetThrottlePct      Desired throttle percent [0..1]
     * @param driverPowerPercent     Driver power/regulator percent [0..1]
     *                               (limits applied power/TE during
     *                               acceleration)
     * @param additionalWeightTonnes Extra consist mass in metric tonnes
     *                               ({@code >=} 0)
     * @param rollingResistanceCoeff Rolling resistance coefficient c_rr
     *                               ({@code >=} 0), e.g., ~0.002
     * @param layoutScaleRatio       Layout scale ratio (full-scale / model),
     *                               e.g., 87.0 for HO
     * @param speedFactor            If {@code >} 0, throttle commands are
     *                               divided by this factor before enqueuing
     */
    public void runPhysicsAccelerationToTargetThrottle(
            jmri.DccThrottle t,
            float targetThrottlePct,
            float driverPowerPercent,
            float additionalWeightTonnes,
            float rollingResistanceCoeff,
            float layoutScaleRatio,
            float speedFactor) {
        if (t == null) {
            log.warn("runPhysicsAccelerationToTargetThrottle called with null throttle; ignoring.");
            return;
        }
        float speedFactorSafe = (speedFactor > 0.0f) ? speedFactor : 1.0f;
        float driverPct = clampPct(driverPowerPercent);
        float crr = (rollingResistanceCoeff < 0.0f) ? 0.0f : rollingResistanceCoeff;
        float scaleRatio = (layoutScaleRatio <= 0.0f) ? 1.0f : layoutScaleRatio;

        final boolean forward = t.getIsForward();
        final float minPct = this.minReliableOperatingSpeed;
        final float maxPct = this.maxOperatingSpeed;

        // Kill any running timer and clear queue (do NOT call finishChange() which resets limits)
        if (stopTimer != null) {
            stopTimer.stop();
            stopTimer = null;
        }
        synchronized (this) {
            stepQueue = new LinkedList<>();
        }
        _throttle = t;
        lastIssuedSpeedSetting = quantizeToSpeedStep(_throttle, clampPct(_throttle.getSpeedSetting()));

        float thrNow = lastIssuedSpeedSetting;
        float v0_mms = getSpeed(thrNow, forward);
        float vTarget_mms = getSpeed(clampPct(targetThrottlePct), forward);

        float v0_fs = (v0_mms / 1000.0f) * scaleRatio;
        float vTarget_fs = (vTarget_mms / 1000.0f) * scaleRatio;

        float vMin_mms = getSpeed(Math.max(0.0f, minPct), forward);
        float vMin_fs = (vMin_mms / 1000.0f) * scaleRatio;
        if (vTarget_fs < vMin_fs)
            vTarget_fs = vMin_fs;
        if (v0_fs < vMin_fs)
            v0_fs = vMin_fs;

        float vCap_fs_roster = Float.POSITIVE_INFINITY;
        try {
            float kmhRoster = (_re != null) ? _re.getPhysicsMaxSpeedKmh() : 0.0f;
            if (kmhRoster > 0.0f)
                vCap_fs_roster = kmhRoster / 3.6f;
        } catch (Throwable ex) {
            log.debug("runPhysicsAccelerationToTargetThrottle: could not read roster max speed cap", ex);
        }
        vTarget_fs = Math.min(vTarget_fs, vCap_fs_roster);

        float massKg = 1000.0f;
        float powerW = 0.0f;
        float teN = 0.0f;
        boolean mechTransmission = false;
        boolean isSteam = false;
        try {
            float rosterKg = (_re != null) ? _re.getPhysicsWeightKg() : 0.0f;
            float extraKg = Math.max(0.0f, additionalWeightTonnes) * 1000.0f;
            massKg = Math.max(1.0f, rosterKg + extraKg);
            powerW = (_re != null) ? (_re.getPhysicsPowerKw() * 1000.0f) : 0.0f;
            teN = (_re != null) ? (_re.getPhysicsTractiveEffortKn() * 1000.0f) : 0.0f;
            mechTransmission = (_re != null) && _re.isPhysicsMechanicalTransmission();
            jmri.jmrit.roster.RosterEntry.TractionType tt =
                    (_re != null) ? _re.getPhysicsTractionType()
                            : jmri.jmrit.roster.RosterEntry.TractionType.DIESEL_ELECTRIC;
            isSteam = (tt == jmri.jmrit.roster.RosterEntry.TractionType.STEAM);
        } catch (Throwable ex) {
            log.warn("RosterEntry missing physics fields; falling back to immediate set.", ex);
        }

        final float powerExpSteam = 0.85f;
        float alphaPower =
                isSteam ? (driverPct <= 0.0f ? 0.0f : (float) Math.pow(driverPct, powerExpSteam)) : driverPct;
        float alphaTE = driverPct <= 0.0f ? 0.0f : driverPct;
        float P_avail = powerW * alphaPower;
        float TE_avail = teN * alphaTE;

        final int internalSliceMs = 50;
        final float dt = internalSliceMs / 1000.0f;
        final int minCmdMs = getEffectiveMinCommandIntervalMs();

        java.util.LinkedList<SpeedSetting> plan = new java.util.LinkedList<>();

        float v_fs = v0_fs;

        final float[] gearFsMps = new float[]{
                15f * 0.44704f,
                27f * 0.44704f,
                41f * 0.44704f
        };
        boolean[] gearPauseDone = new boolean[gearFsMps.length];
        for (int gi = 0; gi < gearPauseDone.length; gi++) {
            gearPauseDone[gi] = (v_fs >= gearFsMps[gi]);
        }

        // Bucket accumulator for rate limiting.
        int bucketMs = 0;
        float bucketSpeedTime = 0.0f; // sum(mms * seconds)

        int safety = 0;
        while (v_fs < vTarget_fs && safety < 10000) {
            float v_guard = Math.max(0.01f, v_fs);
            float F_power = (P_avail > 0.0f) ? (P_avail / v_guard) : 0.0f;
            float F_drive = (TE_avail > 0.0f) ? Math.min(TE_avail, F_power) : F_power;

            final float g = 9.80665f;
            float F_rr = crr * massKg * g;
            float a_fs = (F_drive - F_rr) / massKg;
            if (a_fs < 0.0f)
                a_fs = 0.0f;

            float stepDt = dt;
            float v_next_fs = v_fs + a_fs * stepDt;
            boolean finalStep = false;
            if (a_fs > 0.0f && v_next_fs > vTarget_fs) {
                stepDt = Math.max(0.001f, (vTarget_fs - v_fs) / a_fs);
                finalStep = true;
                v_next_fs = v_fs + a_fs * stepDt;
            }

            // Gear-change pause (coast) if mechanical transmission and crossing a threshold
            boolean pausedThisSlice = false;
            if (mechTransmission) {
                for (int gi = 0; gi < gearFsMps.length; gi++) {
                    if (!gearPauseDone[gi]) {
                        float sTrig = gearFsMps[gi];
                        if ((vTarget_fs >= sTrig) && (v_fs < sTrig) && (v_next_fs >= sTrig)) {
                            final float pauseSec = 3.5f;
                            float left = pauseSec;
                            float aCoast_fs = -(crr * g);
                            while (left > 0.0f) {
                                float chunk = Math.min(dt, left);
                                float v_next_coast = v_fs + aCoast_fs * chunk;
                                if (v_next_coast < vMin_fs)
                                    v_next_coast = vMin_fs;
                                float v_mid_coast_fs = 0.5f * (v_fs + v_next_coast);
                                float v_mid_model_ms = v_mid_coast_fs / scaleRatio;
                                float v_mid_mms = v_mid_model_ms * 1000.0f;

                                int ms = Math.max(1, Math.round(chunk * 1000.0f));
                                bucketMs += ms;
                                bucketSpeedTime += v_mid_mms * (ms / 1000.0f);

                                if (bucketMs >= minCmdMs) {
                                    float bucketSec = bucketMs / 1000.0f;
                                    float avgMms = (bucketSec > 0.0f) ? (bucketSpeedTime / bucketSec) : 0.0f;
                                    float thr = throttleForSpeedMms(avgMms, forward, minPct, maxPct);
                                    thr = clampPct(thr / speedFactorSafe);
                                    thr = quantizeToSpeedStep(_throttle, thr);
                                    plan.add(new SpeedSetting(thr, bucketMs, false));
                                    bucketMs = 0;
                                    bucketSpeedTime = 0.0f;
                                }

                                v_fs = v_next_coast;
                                left -= chunk;
                                safety++;
                                if (safety >= 10000)
                                    break;
                            }
                            gearPauseDone[gi] = true;
                            pausedThisSlice = true;
                            break;
                    }
                }
            }
        }
        if (pausedThisSlice) {
            continue;
        }

        float v_mid_fs = 0.5f * (v_fs + v_next_fs);
        float v_mid_model_ms = v_mid_fs / scaleRatio;
        float v_mid_mms = v_mid_model_ms * 1000.0f;

        int ms = Math.max(1, Math.round(stepDt * 1000.0f));
        bucketMs += ms;
        bucketSpeedTime += v_mid_mms * (ms / 1000.0f);

        // flush bucket
        if (bucketMs >= minCmdMs || finalStep) {
            float bucketSec = bucketMs / 1000.0f;
            float avgMms = (bucketSec > 0.0f) ? (bucketSpeedTime / bucketSec) : 0.0f;
            float thr = throttleForSpeedMms(avgMms, forward, minPct, maxPct);
            thr = clampPct(thr / speedFactorSafe);
            thr = quantizeToSpeedStep(_throttle, thr);
            plan.add(new SpeedSetting(thr, bucketMs, false));
            bucketMs = 0;
            bucketSpeedTime = 0.0f;
        }

        v_fs = v_next_fs;
        safety++;
        if (finalStep)
            break;
    }

    // Flush any remaining bucket content
    if (bucketMs > 0) {
        float bucketSec = bucketMs / 1000.0f;
        float avgMms = (bucketSec > 0.0f) ? (bucketSpeedTime / bucketSec) : 0.0f;
        float thr = throttleForSpeedMms(avgMms, forward, minPct, maxPct);
        thr = clampPct(thr / speedFactorSafe);
        thr = quantizeToSpeedStep(_throttle, thr);
        plan.add(new SpeedSetting(thr, bucketMs, false));
    }

    if (plan.isEmpty()) {
        float thrFinal = throttleForSpeedMms(vTarget_mms, forward, minPct, maxPct);
        thrFinal = clampPct(thrFinal / speedFactorSafe);
        thrFinal = quantizeToSpeedStep(_throttle, thrFinal);
        lastIssuedSpeedSetting = thrFinal;
        _throttle.setSpeedSetting(thrFinal);
        return;
    }

    synchronized (this) {
        for (SpeedSetting ss : plan) {
            stepQueue.addLast(ss);
            if (profileInTestMode)
                testSteps.add(ss);
        }
    }
    if (stopTimer == null) {
        setNextStep();
    }
}
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RosterSpeedProfile.class);

}
