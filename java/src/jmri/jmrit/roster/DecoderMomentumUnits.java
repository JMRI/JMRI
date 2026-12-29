package jmri.jmrit.roster;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.CheckForNull;

import jmri.InstanceManager;
import jmri.jmrit.decoderdefn.DecoderFile;
import jmri.jmrit.decoderdefn.DecoderIndexFile;

/**
 * The time a decoder's momentum CVs (CV3 and CV4) stand for, by decoder.
 * <p>
 * NMRA S-9.2.2 gives CV3 (CV4 for deceleration) as CV × 0.896 s divided by the
 * number of speed steps in use, per speed step, so CV × 0.896 s from stop to
 * full speed. Not every decoder follows it. ESU's LokPilot V4.0, LokSound V4.0,
 * LokSound Select, LokPilot 5 and LokSound 5 take CV × 0.25 s from stop to full
 * speed, as their manuals and JMRI's own decoder definitions
 * ({@code xml/decoders/esu/v4standardCVs.xml} and {@code v5standardCVs.xml})
 * say. ZIMO's MX, MS and MN decoders take CV × 0.9 s, Doehler &amp; Haass's
 * train decoders (DH05C to DH21A) CV × 1 s, and Massoth's eMOTION decoders
 * CV × 0.5 s, as their manuals say; JMRI's decoder index gives the maker of a
 * family. Other decoders, including ESU's older families, the ESU-made models
 * of other brands and the makers' families whose manuals have not been
 * checked, are taken to follow the standard.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class DecoderMomentumUnits {

    /** Seconds from stop to full speed for each unit of CV3 or CV4, NMRA S-9.2.2. */
    public static final float NMRA_SECONDS_PER_UNIT = 0.896f;

    /** Seconds from stop to full speed for each unit of CV3 or CV4, ESU V4 and 5. */
    public static final float ESU_SECONDS_PER_UNIT = 0.25f;

    /**
     * Seconds from stop to full speed for each unit of CV3 or CV4, ZIMO.
     *
     * @since 5.19.3
     */
    public static final float ZIMO_SECONDS_PER_UNIT = 0.9f;

    /**
     * Seconds from stop to full speed for each unit of CV3 or CV4, Doehler
     * &amp; Haass train decoders.
     *
     * @since 5.19.3
     */
    public static final float DOEHLER_HAASS_SECONDS_PER_UNIT = 1.0f;

    /**
     * Seconds from stop to full speed for each unit of CV3 or CV4, Massoth
     * eMOTION.
     *
     * @since 5.19.3
     */
    public static final float MASSOTH_SECONDS_PER_UNIT = 0.5f;

    /** Makers' names as in JMRI's decoder index. */
    private static final String ZIMO = "Zimo"; // NOI18N
    private static final String DOEHLER_HAASS = "Doehler und Haass"; // NOI18N
    private static final String MASSOTH = "Massoth Elektronik, GmbH"; // NOI18N
    private static final String DOEHLER_HAASS_TRAIN_FAMILIES = "Train Decoders"; // NOI18N
    private static final String MASSOTH_EMOTION_FAMILY = "Massoth eMOTION"; // NOI18N

    /** The maker of each family asked about, "" if the index doesn't know it. */
    private static final Map<String, String> MAKERS = new ConcurrentHashMap<>();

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
        String maker = makerOf(family);
        if (ZIMO.equals(maker)) {
            return ZIMO_SECONDS_PER_UNIT;
        }
        if (DOEHLER_HAASS.equals(maker) && family.startsWith(DOEHLER_HAASS_TRAIN_FAMILIES)) {
            return DOEHLER_HAASS_SECONDS_PER_UNIT;
        }
        if (MASSOTH.equals(maker) && family.equals(MASSOTH_EMOTION_FAMILY)) {
            return MASSOTH_SECONDS_PER_UNIT;
        }
        return NMRA_SECONDS_PER_UNIT;
    }

    /**
     * Seconds from stop to full speed for each unit of CV3 or CV4, for the
     * decoder in a roster entry, as a double with the same decimal value, so
     * that 0.896 is 0.896 and not 0.8960000276565552.
     *
     * @param re the roster entry; may be null
     * @return the seconds per unit
     * @since 5.19.3
     */
    public static double secondsPerUnitAsDouble(@CheckForNull RosterEntry re) {
        return Double.parseDouble(Float.toString(secondsPerUnit(re)));
    }

    /**
     * @param family a decoder family
     * @return its maker, as JMRI's decoder index names it, or "" if the index
     *         has no such family
     */
    private static String makerOf(String family) {
        return MAKERS.computeIfAbsent(family, f -> {
            List<DecoderFile> files = InstanceManager.getDefault(DecoderIndexFile.class)
                    .matchingDecoderList(null, f, null, null, null, null);
            return files.isEmpty() ? "" : files.get(0).getMfg();
        });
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

    /**
     * The time the decoder in a roster entry takes to bring its loco from
     * full speed to a stand: its CV4, as the roster entry's file has it (as
     * DecoderPro last read or wrote it), in the decoder's own units. CV24,
     * which adjusts it for a decoder in a consist, is not used: a roster
     * entry can't say what the decoders in a consist apply.
     *
     * @param re the roster entry; may be null
     * @return the seconds; 0 if the decoder has no momentum to slow by, or
     *         the roster entry's CV values can't be had
     * @since 5.19.3
     */
    public static float decelerationSeconds(@CheckForNull RosterEntry re) {
        return momentumSeconds(re, "4");
    }

    /**
     * The time the decoder in a roster entry takes to bring its loco from a
     * stand to full speed: its CV3, as the roster entry's file has it (as
     * DecoderPro last read or wrote it), in the decoder's own units. CV23,
     * which adjusts it for a decoder in a consist, is not used: a roster
     * entry can't say what the decoders in a consist apply.
     *
     * @param re the roster entry; may be null
     * @return the seconds; 0 if the decoder has no momentum to speed up by,
     *         or the roster entry's CV values can't be had
     * @since 5.19.4
     */
    public static float accelerationSeconds(@CheckForNull RosterEntry re) {
        return momentumSeconds(re, "3");
    }

    /**
     * @param re the roster entry; may be null
     * @param cv the momentum CV, "3" or "4"
     * @return the time it gives between a stand and full speed, seconds; 0
     *         where the roster entry's file doesn't have it
     */
    private static float momentumSeconds(@CheckForNull RosterEntry re, String cv) {
        if (re == null || jmri.InstanceManager.getNullableDefault(RosterConfigManager.class) == null) {
            return 0.0f; // no roster entry, or no roster to have its file
        }
        java.util.Map<String, Integer> cvs = new java.util.HashMap<>();
        if (!DecoderStartDelay.read(re, cvs, new java.util.HashSet<>())) {
            return 0.0f;
        }
        Integer value = cvs.get(cv);
        return value == null ? 0.0f : Math.max(0, Math.min(255, value)) * secondsPerUnit(re);
    }
}
