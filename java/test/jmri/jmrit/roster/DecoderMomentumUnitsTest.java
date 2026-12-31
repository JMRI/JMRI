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
    public void testMakersFromTheDecoderIndex() {
        assertThat(DecoderMomentumUnits.secondsPerUnit("MS Sound (version 5+)", "MS450"))
                .as("ZIMO MS").isEqualTo(DecoderMomentumUnits.ZIMO_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("MN Non-Sound (version 5+)", null))
                .as("ZIMO MN").isEqualTo(DecoderMomentumUnits.ZIMO_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("Zimo MX640", "MX640"))
                .as("ZIMO MX").isEqualTo(DecoderMomentumUnits.ZIMO_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("Train Decoders (2020)", null))
                .as("D&H train decoders").isEqualTo(DecoderMomentumUnits.DOEHLER_HAASS_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("Massoth eMOTION", null))
                .as("Massoth eMOTION").isEqualTo(DecoderMomentumUnits.MASSOTH_SECONDS_PER_UNIT);
    }

    @Test
    public void testUncheckedFamiliesOfThoseMakersAreNmra() {
        // these makers' other families: their manuals have not been checked
        assertThat(DecoderMomentumUnits.secondsPerUnit("Sound Decoders (2020)", null))
                .as("D&H sound decoders").isEqualTo(DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("Massoth PIKO", null))
                .as("Massoth-made PIKO decoders").isEqualTo(DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT);
        assertThat(DecoderMomentumUnits.secondsPerUnit("No Such Family", null))
                .as("a family the decoder index doesn't have").isEqualTo(DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT);
    }

    @Test
    public void testAsDoubleKeepsTheDecimalValue() {
        assertThat(DecoderMomentumUnits.secondsPerUnitAsDouble(null)).isEqualTo(0.896);
        RosterEntry re = new RosterEntry();
        re.setDecoderFamily("MS Sound (version 5+)");
        assertThat(DecoderMomentumUnits.secondsPerUnitAsDouble(re)).isEqualTo(0.9);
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
