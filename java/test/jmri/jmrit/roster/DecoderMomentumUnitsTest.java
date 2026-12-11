package jmri.jmrit.roster;

import static org.assertj.core.api.Assertions.assertThat;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Which decoders' momentum CVs stand for a time other than NMRA S-9.2.2's.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DecoderMomentumUnitsTest {

    @Test
    public void testEsuV4AndV5() {
        assertThat(DecoderMomentumUnits.secondsPerUnit("ESU LokPilot V4.0", "LokPilot V4.0"))
                .isEqualTo(DecoderMomentumUnits.ESU_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("ESU LokSound V4.0", "LokSound V4.0"))
                .isEqualTo(DecoderMomentumUnits.ESU_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("ESU LokSound Select", "LokSound Select"))
                .isEqualTo(DecoderMomentumUnits.ESU_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("ESU LokPilot 5", "LokPilot 5 micro Next18"))
                .isEqualTo(DecoderMomentumUnits.ESU_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("ESU LokSound 5", "LokSound 5 XL"))
                .isEqualTo(DecoderMomentumUnits.ESU_SECONDS_PER_UNIT);
    }

    @Test
    public void testOthersAreNmra() {
        // ESU-made models of other brands in the 5 families follow the standard
        assertThat(DecoderMomentumUnits.secondsPerUnit("ESU LokSound 5", "Essential Sound Unit"))
                .isEqualTo(DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("ESU LokPilot 3.0", "LokPilot V3.0"))
                .isEqualTo(DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("Tsunami2 Diesel", "TSU-2200"))
                .isEqualTo(DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit(null, null))
                .isEqualTo(DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("ESU LokSound 5", null))
                .isEqualTo(DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit((RosterEntry) null))
                .isEqualTo(DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT);
    }

    @Test
    public void testRosterEntry() {
        RosterEntry re = new RosterEntry();
        re.setDecoderFamily("ESU LokSound 5");
        re.setDecoderModel("LokSound 5");
        assertThat(DecoderMomentumUnits.secondsPerUnit(re)).isEqualTo(DecoderMomentumUnits.ESU_SECONDS_PER_UNIT);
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
