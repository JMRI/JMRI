package jmri.jmrit.trainrecord;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BasicRosterEntry;
import jmri.InvokeOnLayoutThread;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.trainrecord.TrainPositionEstimator.Momentum;

/**
 * The decoder momentum of each train's loco, for code that asks often. A
 * roster file can hold a thousand CVs, so each is read once, and again only
 * when it has changed, as when DecoderPro saves it.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public final class RosterMomentum {

    private final Map<RosterEntry, FromFile> known = new HashMap<>();

    /**
     * @param entry the loco's roster entry, or null
     * @return its momentum; none if it isn't in the roster
     * @see Momentum#fromRoster(RosterEntry)
     */
    @Nonnull
    @InvokeOnLayoutThread
    public Momentum of(@CheckForNull BasicRosterEntry entry) {
        if (!(entry instanceof RosterEntry)) {
            return Momentum.NONE;
        }
        RosterEntry re = (RosterEntry) entry;
        File file = new File(Roster.getDefault().getRosterFilesLocation() + re.getFileName());
        long modified = file.lastModified(); // 0 if there is no file
        long length = file.length();
        FromFile last = known.get(re);
        if (last == null || last.modified != modified || last.length != length || !last.file.equals(file)) {
            last = new FromFile(file, modified, length, Momentum.fromRoster(re));
            known.put(re, last);
        }
        return last.momentum;
    }

    /** Forget every loco. */
    @InvokeOnLayoutThread
    public void clear() {
        known.clear();
    }

    /** What was read, and the file as it was then. */
    private static final class FromFile {
        private final File file;
        private final long modified;
        private final long length;
        private final Momentum momentum;

        FromFile(File file, long modified, long length, Momentum momentum) {
            this.file = file;
            this.modified = modified;
            this.length = length;
            this.momentum = momentum;
        }
    }
}
