package jmri.jmrit.roster.swing.speedprofile;

import java.io.File;
import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.JLabel;

import jmri.InstanceManager;
import jmri.jmrit.decoderdefn.DecoderFile;
import jmri.jmrit.decoderdefn.DecoderIndexFile;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.symbolicprog.AbstractValue;
import jmri.jmrit.symbolicprog.CvTableModel;
import jmri.jmrit.symbolicprog.CvValue;
import jmri.jmrit.symbolicprog.VariableTableModel;
import jmri.jmrix.bachrus.speedmatcher.StartingMomentum;

import org.jdom2.Element;
import org.jdom2.JDOMException;

/**
 * What speed matching needs to know of a loco's decoder, from its roster entry
 * and its decoder definition.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class SpeedMatchDecoder {

    /** Whether a decoder has a speed table of the user's own. */
    enum Table {
        /** Its definition has CV67 to CV94. */
        YES,
        /** Its definition doesn't. */
        NO,
        /** JMRI has no definition for it. */
        UNKNOWN
    }

    private static final int CV29_SPEED_TABLE = 0x10;

    private final RosterEntry entry;
    private final CvTableModel stored;

    /**
     * @param entry the loco's roster entry
     */
    SpeedMatchDecoder(@Nonnull RosterEntry entry) {
        this.entry = entry;
        stored = new CvTableModel(new JLabel(), null);
        for (String cv : new String[]{"3", "4", "29"}) { // only CVs already there are loaded
            stored.addCV(cv, false, false, false);
        }
        String file = entry.getFileName();
        if (file != null && new File(Roster.getDefault().getRosterFilesLocation(), file).isFile()) {
            entry.readFile();
            entry.loadCvModel(null, stored);
        }
    }

    /** A CV's value in the roster entry, or null if it has none but the definition's default. */
    @CheckForNull
    private Integer getStored(String number) {
        CvValue cv = stored.getCvByNumber(number);
        return cv == null || cv.getState() == AbstractValue.ValueState.UNKNOWN
                || cv.getState() == AbstractValue.ValueState.FROMDEFAULT ? null : cv.getValue();
    }

    /**
     * @return the loco's momentum, or null if the roster entry doesn't say
     */
    @CheckForNull
    StartingMomentum getMomentum() {
        Integer cv3 = getStored("3");
        Integer cv4 = getStored("4");
        return cv3 == null || cv4 == null ? null : new StartingMomentum(cv3, cv4);
    }

    /**
     * @return true if the roster entry's CV29 says the decoder doesn't use its
     *         speed table; false if it does, or that isn't known
     */
    boolean isTableOff() {
        Integer cv29 = getStored("29");
        return cv29 != null && (cv29 & CV29_SPEED_TABLE) == 0;
    }

    /**
     * @return true for an ESU decoder, which fixes the first and last entries
     *         of its table
     */
    boolean isEsu() {
        return entry.getDecoderFamily().startsWith("ESU ") || "151".equals(entry.getManufacturerID()); // NOI18N
    }

    /**
     * @return whether the decoder has a speed table
     */
    @Nonnull
    Table hasTable() {
        String model = entry.getDecoderModel();
        String family = entry.getDecoderFamily();
        if (model.isEmpty() || family.isEmpty()) {
            return Table.UNKNOWN;
        }
        List<DecoderFile> found = InstanceManager.getDefault(DecoderIndexFile.class).matchingDecoderList(null, family,
                null, null, null, model);
        if (found.isEmpty()) {
            return Table.UNKNOWN;
        }
        DecoderFile file = found.get(0);
        try {
            Element decoder = file.rootFromName(DecoderFile.fileLocation + file.getFileName()).getChild("decoder");
            if (decoder == null) {
                return Table.UNKNOWN;
            }
            JLabel status = new JLabel();
            CvTableModel cvs = new CvTableModel(status, null);
            file.loadVariableModel(decoder, new VariableTableModel(status, new String[]{"Name", "Value"}, cvs)); // NOI18N
            for (int cv = 67; cv <= 94; cv++) {
                if (cvs.getCvByNumber(Integer.toString(cv)) == null) {
                    return Table.NO;
                }
            }
            return Table.YES;
        } catch (JDOMException | java.io.IOException ex) {
            log.warn("Could not read the decoder definition {}", file.getFileName(), ex);
            return Table.UNKNOWN;
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SpeedMatchDecoder.class);
}
