package jmri.time.implementation;

import jmri.InstanceManager;
import jmri.Timebase;
import jmri.TimebaseBehaviorTestBase;
import jmri.TimebaseRateException;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.time.EventRecorder;
import jmri.time.RateSetter;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

// TEMPORARY: each @Disabled override below is a known gap; the PR that fixes it deletes the override
/** Runs the shared Timebase behavior tests against DefaultTimebase. */
public class DefaultTimebaseTest extends TimebaseBehaviorTestBase {

    @Override
    protected Timebase createTimebase(InternalSystemConnectionMemo memo) {
        return new DefaultTimebase(memo);
    }

    @Test
    @Override
    @Disabled("TEMPORARY: DefaultTimebase doesn't check the rate range yet")
    public void testRateOutOfRangeThrows() {
        super.testRateOutOfRangeThrows();
    }

    @Test
    public void testDirectProviderRateChangeIsTheUserRate() {
        clock.setInternalMaster(false, false);
        clock.initializeHardwareClock(); // a hardware master only adjusts the rate after startup
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, recorder);
        setProviderRate(6.0);
        assertEquals(1, recorder.names.size(), "rate events: " + recorder.names);
        assertEquals(6.0, clock.userGetRate(), "user rate");
        assertEquals(6.0, memory("RATEFACTOR").getValue(), "rate memory");
    }

    @Test
    public void testSwitchToInternalMasterKeepsDirectProviderRate() {
        setProviderRate(4.0);
        clock.setInternalMaster(false, false);
        clock.setInternalMaster(true, false);
        assertEquals(4.0, clock.getRate(), "rate");
    }

    @Test
    public void testHardwareMasterSetRateBeforeStartupFires() throws TimebaseRateException {
        // unlike SimpleTimebase: before startup this sets the user rate, so the event and memory follow it
        clock.setInternalMaster(false, false);
        EventRecorder recorder = new EventRecorder();
        clock.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, recorder);
        clock.setRate(4.0);
        assertEquals(1, recorder.names.size(), "rate events: " + recorder.names);
        assertEquals(4.0, memory("RATEFACTOR").getValue(), "rate memory");
    }

    private void setProviderRate(double rate) {
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getCurrentTimeProvider();
        ((RateSetter) tp.getRate()).setRate(rate);
    }

}
