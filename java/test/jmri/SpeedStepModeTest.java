package jmri;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test simple functioning of SpeedStepMode
 *
 * @author Austin Hendrix Copyright (C) 2019
 */
public class SpeedStepModeTest {

    @Test
    public void testValidValues() {
        for( SpeedStepMode mode : SpeedStepMode.values()) {
            assertNotNull(mode.name);
            assertTrue(mode.name.length() > 0);

            assertNotNull(mode.description);
            assertTrue(mode.description.length() > 0);

            assertTrue(mode.numSteps > 0);

            assertTrue(mode.increment >= 0);
        }
    }

    @Test
    public void testQuantise() {
        assertEquals(0.5f, SpeedStepMode.NMRA_DCC_128.quantise(0.5f));
        assertEquals(1 / 126f, SpeedStepMode.NMRA_DCC_128.quantise(0.001f), "at least the first step");
        assertEquals(1f, SpeedStepMode.NMRA_DCC_128.quantise(1f));
        assertEquals(1f, SpeedStepMode.NMRA_DCC_28.quantise(1.2f), "no more than the top step");
        assertEquals(14 / 28f, SpeedStepMode.NMRA_DCC_28.quantise(0.51f));
        assertEquals(4 / 14f, SpeedStepMode.NMRA_DCC_14.quantise(0.3f));
        assertEquals(0f, SpeedStepMode.NMRA_DCC_28.quantise(0f));
        assertEquals(-1f, SpeedStepMode.NMRA_DCC_28.quantise(-1f), "an emergency stop as it is");
        assertEquals(0.37f, SpeedStepMode.UNKNOWN.quantise(0.37f), "steps not known: as asked");
        assertEquals(0.37f, SpeedStepMode.INCREMENTAL.quantise(0.37f), "steps not known: as asked");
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
