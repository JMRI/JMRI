package jmri.jmrit.roster;

import javax.annotation.CheckForNull;


/**
 * The time a decoder's momentum CVs (CV3 and CV4) stand for, by decoder.
 * <p>
 * NMRA S-9.2.2 gives CV3 (CV4 for deceleration) as CV × 0.896 s divided by the
 * number of speed steps in use, per speed step, so CV × 0.896 s from stop to
 * full speed. Not every decoder follows it. ESU's LokPilot V4.0, LokSound V4.0,
 * LokSound Select, LokPilot 5 and LokSound 5 take CV × 0.25 s from stop to full
 * speed, as their manuals and JMRI's own decoder definitions
 * ({@code xml/decoders/esu/v4standardCVs.xml} and {@code v5standardCVs.xml})
 * say. Other decoders, including ESU's older families and the ESU-made models
 * of other brands, are taken to follow the standard.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class DecoderMomentumUnits {

    /** Seconds from stop to full speed for each unit of CV3 or CV4, NMRA S-9.2.2. */
    public static final float NMRA_SECONDS_PER_UNIT = 0.896f;

    /** Seconds from stop to full speed for each unit of CV3 or CV4, ESU V4 and 5. */
    public static final float ESU_SECONDS_PER_UNIT = 0.25f;

    private static final String[] ESU_V4_FAMILIES = {
        "ESU LokPilot V4.0", "ESU LokSound V4.0", "ESU LokSound Select"};
    private static final String[] ESU_5_FAMILIES = {"ESU LokPilot 5", "ESU LokSound 5"};
    private static final String[] ESU_5_MODELS = {"LokPilot 5", "LokSound 5"};

    private DecoderMomentumUnits() {
    }

    /**
     * Seconds from stop to full speed for each unit of CV3 or CV4.
     *
     * @param family the decoder family, as in the roster entry; may be null
     * @param model  the decoder model, as in the roster entry; may be null
     * @return the seconds per unit; {@link #NMRA_SECONDS_PER_UNIT} unless the
     *         decoder is known to differ
     */
    public static float secondsPerUnit(@CheckForNull String family, @CheckForNull String model) {
        if (family == null) {
            return NMRA_SECONDS_PER_UNIT;
        }
        for (String f : ESU_V4_FAMILIES) {
            if (f.equals(family)) {
                return ESU_SECONDS_PER_UNIT;
            }
        }
        for (String f : ESU_5_FAMILIES) {
            if (f.equals(family) && model != null) {
                // the 5 families also hold ESU-made models of other brands,
                // which follow the standard
                for (String m : ESU_5_MODELS) {
                    if (model.startsWith(m)) {
                        return ESU_SECONDS_PER_UNIT;
                    }
                }
            }
        }
        return NMRA_SECONDS_PER_UNIT;
    }

    /**
     * Seconds from stop to full speed for each unit of CV3 or CV4, for the
     * decoder in a roster entry.
     *
     * @param re the roster entry; may be null
     * @return the seconds per unit; {@link #NMRA_SECONDS_PER_UNIT} unless the
     *         decoder is known to differ
     */
    public static float secondsPerUnit(@CheckForNull RosterEntry re) {
        if (re == null) {
            return NMRA_SECONDS_PER_UNIT;
        }
        return secondsPerUnit(re.getDecoderFamily(), re.getDecoderModel());
    }
}
