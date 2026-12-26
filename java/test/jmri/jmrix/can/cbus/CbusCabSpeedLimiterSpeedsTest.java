package jmri.jmrix.can.cbus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests of the speeds {@link CbusCabSpeedLimiter} sends.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class CbusCabSpeedLimiterSpeedsTest {

    @Test
    public void testNeverAboveTheSetting() {
        for (int mode : new int[]{CbusConstants.CBUS_SS_128, CbusConstants.CBUS_SS_28,
            CbusConstants.CBUS_SS_28_INTERLEAVE, CbusConstants.CBUS_SS_14}) {
            for (float setting = 0; setting <= 1; setting += 0.003f) {
                float back = CbusLocoSpeedSource.toSpeedSetting(CbusCabSpeedLimiter.toCbusSpeed(setting, mode), mode);
                assertTrue(back >= 0 && back <= setting + 0.0001f, setting + " in mode " + mode + " sent as " + back);
            }
            assertEquals(1.0f, CbusLocoSpeedSource.toSpeedSetting(CbusCabSpeedLimiter.toCbusSpeed(1, mode), mode),
                    0.0001f, "full speed");
        }
    }

    @Test
    public void testEachStepIsItself() {
        for (int speed = 2; speed < 128; speed++) {
            assertEquals(speed, CbusCabSpeedLimiter.toCbusSpeed(
                    CbusLocoSpeedSource.toSpeedSetting(speed, CbusConstants.CBUS_SS_128), CbusConstants.CBUS_SS_128));
        }
        for (int speed = 4; speed < 32; speed++) {
            assertEquals(speed, CbusCabSpeedLimiter.toCbusSpeed(
                    CbusLocoSpeedSource.toSpeedSetting(speed, CbusConstants.CBUS_SS_28), CbusConstants.CBUS_SS_28));
        }
        for (int speed = 2; speed < 16; speed++) {
            assertEquals(speed, CbusCabSpeedLimiter.toCbusSpeed(
                    CbusLocoSpeedSource.toSpeedSetting(speed, CbusConstants.CBUS_SS_14), CbusConstants.CBUS_SS_14));
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
