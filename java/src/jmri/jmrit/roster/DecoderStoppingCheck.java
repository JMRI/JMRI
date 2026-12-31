package jmri.jmrit.roster;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeSet;

import javax.annotation.Nonnull;

import jmri.jmrit.XmlFile;

import org.jdom2.Element;
import org.jdom2.JDOMException;

/**
 * What a locomotive's decoder settings, as kept in its roster file, mean for
 * starting and stopping it automatically: the time its momentum CVs stand for,
 * delays before it starts to move, braking to a set distance, and which of
 * those values were never read from the decoder.
 * <p>
 * It only reads the roster file and reports; it changes nothing. A setting is
 * reported only where the roster entry's decoder definition names it (the
 * roster file keeps each variable under its definition's item name), so a CV
 * that means something else on another decoder is not misread.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class DecoderStoppingCheck {

    // decoder definition items, as named in xml/decoders
    static final String ESU_START_DELAY = "ESU V4 Starting Delay";              // CV124 bit 2
    static final String ESU_START_DELAY_TIME = "ESU V4 Starting Delay Time";    // CV252, 0.06535 s
    static final String ESU_CONSTANT_BRAKE = "ESU V4 Constant Brake";           // CV27 bit 7
    static final String ESU_CONSTANT_BRAKE_FORWARD = "ESU V4 Constant Brake Forward"; // CV254
    static final String ESU_CONSTANT_BRAKE_REVERSE = "ESU V4 Constant Brake Reverse"; // CV255
    static final String ZIMO_DISTANCE_STOPPING = "Distance controlled stopping"; // CV140
    static final String ZIMO_DISTANCE = "Distance controlled stopping Distance"; // CV141
    static final String ZIMO_START_DELAY = "Delayed start after blow-off time";  // CV273
    // CV309: 0 for none, else the function key; the files name it with either case
    static final Set<String> ZIMO_BRAKE_KEY = Set.of("Brake Key", "Brake key");

    private static final Set<String> READ_STATES = Set.of("READ", "STORED");

    private final Map<String, Integer> cvs = new HashMap<>();
    private final Map<String, String> cvStates = new HashMap<>();
    private final Set<String> items = new HashSet<>();
    private final Set<String> notRead = new TreeSet<>((a, b) -> {
        try {
            return Integer.compare(Integer.parseInt(a), Integer.parseInt(b));
        } catch (NumberFormatException e) {
            return a.compareTo(b);
        }
    });

    private DecoderStoppingCheck() {
    }

    /**
     * Check a roster entry's decoder settings.
     *
     * @param re the roster entry
     * @return one line for each finding, in the user's language
     */
    @Nonnull
    public static List<String> check(@Nonnull RosterEntry re) {
        DecoderStoppingCheck c = new DecoderStoppingCheck();
        Element values = c.readValues(re);
        return c.findings(re, values != null);
    }

    private Element readValues(RosterEntry re) {
        String fileName = re.getFileName();
        if (fileName == null) {
            return null;
        }
        Element root;
        try {
            root = new XmlFile() {}.rootFromFile(
                    new File(Roster.getDefault().getRosterFilesLocation() + fileName));
        } catch (IOException | JDOMException e) {
            return null;
        }
        Element loco = root.getChild("locomotive");
        Element values = loco == null ? null : loco.getChild("values");
        if (values == null) {
            return null;
        }
        for (Element cv : values.getChildren("CVvalue")) {
            String name = cv.getAttributeValue("name");
            if (name == null) {
                continue;
            }
            try {
                cvs.put(name, Integer.valueOf(cv.getAttributeValue("value")));
            } catch (NumberFormatException e) {
                continue;
            }
            String state = cv.getAttributeValue("state");
            if (state != null) {
                cvStates.put(name, state);
            }
        }
        Element def = values.getChild("decoderDef");
        if (def != null) {
            for (Element v : def.getChildren("varValue")) {
                String item = v.getAttributeValue("item");
                if (item != null) {
                    items.add(item);
                }
            }
        }
        return values;
    }

    /** The value of a CV, noting it if it was not read from the decoder. */
    private int cv(String name) {
        Integer v = cvs.get(name);
        String state = cvStates.get(name);
        if (v != null && state != null && !READ_STATES.contains(state)) {
            notRead.add(name);
        }
        return v == null ? 0 : v;
    }

    private List<String> findings(RosterEntry re, boolean haveValues) {
        List<String> out = new ArrayList<>();
        out.add(Bundle.getMessage("CheckDecoder", nonNull(re.getDecoderFamily()), nonNull(re.getDecoderModel())));
        out.add(roles(re));
        if (!haveValues || cvs.isEmpty()) {
            out.add(Bundle.getMessage("CheckNoValues"));
            return out;
        }

        // momentum
        float unit = DecoderMomentumUnits.secondsPerUnit(re);
        int cv3 = cv("3");
        int cv4 = cv("4");
        String units = Float.compare(unit, DecoderMomentumUnits.NMRA_SECONDS_PER_UNIT) == 0
                ? Bundle.getMessage("CheckUnitsNmra") : Bundle.getMessage("CheckUnitsMaker", unit);
        out.add(Bundle.getMessage("CheckMomentum", cv3, cv4, seconds(cv3 * unit), seconds(cv4 * unit), units));
        int cv23 = cv("23");
        int cv24 = cv("24");
        if (cv23 != 0 || cv24 != 0) {
            out.add(Bundle.getMessage("CheckConsistMomentum", cv23, cv24));
        }

        // delays before the loco moves
        if (items.contains(ESU_START_DELAY) && (cv("124") & 0x04) != 0) {
            out.add(Bundle.getMessage("CheckEsuStartDelay"));
        }
        if (items.contains(ESU_START_DELAY_TIME) && cv("252") > 0) {
            out.add(Bundle.getMessage("CheckEsuStartDelayTime", seconds(cv("252") * 0.06535f)));
        }
        if (items.contains(ZIMO_START_DELAY) && cv("273") > 0) {
            int v = cv("273");
            out.add(v == 1 ? Bundle.getMessage("CheckZimoStartDelayStep")
                    : Bundle.getMessage("CheckZimoStartDelay", seconds(v / 10.0f)));
        }

        // braking to a set distance when told speed step 0
        if (items.contains(ESU_CONSTANT_BRAKE) && (cv("27") & 0x80) != 0) {
            out.add(Bundle.getMessage("CheckEsuConstantBrake",
                    items.contains(ESU_CONSTANT_BRAKE_FORWARD) ? cv("254") : 0,
                    items.contains(ESU_CONSTANT_BRAKE_REVERSE) ? cv("255") : 0));
        }
        if (items.contains(ZIMO_DISTANCE_STOPPING)) {
            int v = cv("140");
            if (v == 2 || v == 3 || v == 12 || v == 13) {
                out.add(Bundle.getMessage("CheckZimoDistanceStopping", v,
                        items.contains(ZIMO_DISTANCE) ? cv("141") : 0));
            }
        }

        // a brake key the roster gives no role
        if (items.stream().anyMatch(ZIMO_BRAKE_KEY::contains)) {
            int key = cv("309");
            if (key >= 1 && key <= 28 && !re.getFunctionRoles(key).contains(FunctionRole.BRAKE)) {
                out.add(Bundle.getMessage("CheckBrakeKeyNoRole", key));
            }
        }

        // speed profile
        RosterSpeedProfile profile = re.getSpeedProfile();
        boolean forward = profile != null && profile.hasForwardSpeeds();
        boolean reverse = profile != null && profile.hasReverseSpeeds();
        out.add(forward && reverse ? Bundle.getMessage("CheckProfileBoth")
                : forward ? Bundle.getMessage("CheckProfileForward")
                : reverse ? Bundle.getMessage("CheckProfileReverse")
                : Bundle.getMessage("CheckProfileNone"));

        if (!notRead.isEmpty()) {
            out.add(Bundle.getMessage("CheckNotRead", String.join(", ", notRead)));
        }
        return out;
    }

    /** The roles given in the roster entry, by function. */
    private static String roles(RosterEntry re) {
        StringJoiner list = new StringJoiner(", ");
        for (int fn = 0; fn <= re.getMaxFnNumAsInt(); fn++) {
            for (FunctionRole role : re.getFunctionRoles(fn)) {
                list.add(Bundle.getMessage("CheckRole", fn, role));
            }
        }
        return list.length() == 0 ? Bundle.getMessage("CheckNoRoles") : Bundle.getMessage("CheckRoles", list);
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }

    private static String seconds(float s) {
        return String.format("%.1f", s);
    }
}
