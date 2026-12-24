package jmri.jmrit.roster;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nonnull;

import jmri.jmrit.XmlFile;

import org.jdom2.Element;
import org.jdom2.JDOMException;

/**
 * The delay before a loco starts to move, from rest, as its decoder's settings
 * in the roster file give it, where they do.
 * <p>
 * Only settings the roster entry's decoder definition names are used (the
 * roster file keeps each variable under its definition's item name), so a CV
 * that means something else on another decoder is not misread:
 * <ul>
 * <li>ESU LokPilot 5, "ESU V4 Starting Delay Time", CV252, 0.06535 s a unit;
 * <li>Zimo, "Delayed start after blow-off time", CV273, tenths of a second
 * from 2 (1 means the blow-off plays on speed step 1, for no set time).
 * </ul>
 * ESU sound decoders' wait for their engine sound, and their move-off delay,
 * are set in the sound project, not in CVs, so they must be measured.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public final class DecoderStartDelay {

    static final String ESU_START_DELAY_TIME = "ESU V4 Starting Delay Time";   // CV252
    static final String ZIMO_START_DELAY = "Delayed start after blow-off time"; // CV273

    private DecoderStartDelay() {
    }

    /**
     * The start delay a roster entry's decoder settings give.
     *
     * @param re the roster entry
     * @return the delay in milliseconds; 0 if the settings give none; -1 if
     *         they don't say (no values, or a decoder this doesn't know)
     */
    public static float fromRoster(@Nonnull RosterEntry re) {
        Map<String, Integer> cvs = new HashMap<>();
        Set<String> items = new HashSet<>();
        if (!read(re, cvs, items)) {
            return -1.0f;
        }
        if (items.contains(ESU_START_DELAY_TIME)) {
            Integer v = cvs.get("252");
            return v == null ? -1.0f : Math.round(v * 65.35f);
        }
        if (items.contains(ZIMO_START_DELAY)) {
            Integer v = cvs.get("273");
            if (v == null || v == 1) {
                return -1.0f;
            }
            return v * 100.0f;
        }
        return -1.0f;
    }

    /**
     * Read a roster entry's CV values and the items of its decoder
     * definition from its file.
     *
     * @return false if it has no file, or the file has no values
     */
    static boolean read(RosterEntry re, Map<String, Integer> cvs, Set<String> items) {
        String fileName = re.getFileName();
        if (fileName == null) {
            return false;
        }
        Element root;
        try {
            root = new XmlFile() {}.rootFromFile(new File(Roster.getDefault().getRosterFilesLocation() + fileName));
        } catch (IOException | JDOMException e) {
            return false;
        }
        Element loco = root.getChild("locomotive");
        Element values = loco == null ? null : loco.getChild("values");
        if (values == null) {
            return false;
        }
        for (Element cv : values.getChildren("CVvalue")) {
            try {
                cvs.put(cv.getAttributeValue("name"), Integer.valueOf(cv.getAttributeValue("value")));
            } catch (NumberFormatException e) {
                // skip it
            }
        }
        Element def = values.getChild("decoderDef");
        if (def != null) {
            for (Element v : def.getChildren("varValue")) {
                if (v.getAttributeValue("item") != null) {
                    items.add(v.getAttributeValue("item"));
                }
            }
        }
        return true;
    }
}
