package jmri.managers;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.AddressedIdTag;
import jmri.BasicRosterEntry;
import jmri.IdTag;
import jmri.LocoAddress;
import jmri.RailCom;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;

/**
 * Tells which train a Reporter's report is of. It is, in turn:
 * <ul>
 * <li>the train whose record has the ID tag, roster entry or name
 * reported;</li>
 * <li>for an ID tag with a user name, the train of that name, or with a loco
 * with that roster ID;</li>
 * <li>for a report of a loco's address, as from RailCom or transponding, the
 * train with that loco.</li>
 * </ul>
 * A loco in the roster with no train record gets one, named after it. Any other
 * report, such as the tag of a wagon, is of no train.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
class ReportedTrain {

    /** Such as 1234; 1234:2, which LISSY gives with a kind of train; or 1234 enter, from another JMRI. */
    private static final Pattern ADDRESS = Pattern.compile("(\\d{1,5})(?::\\d+| (?:enter|seen).*)?"); // NOI18N

    private final TrainRecordManager manager;

    /**
     * @param manager the manager of the train records
     */
    ReportedTrain(@Nonnull TrainRecordManager manager) {
        this.manager = manager;
    }

    /**
     * @param report a Reporter's report
     * @return the train, or null if it is of none
     */
    @CheckForNull
    TrainRecord find(@Nonnull Object report) {
        TrainRecord r = manager.getByValue(report);
        if (r != null) {
            return r;
        }
        if (report instanceof BasicRosterEntry) {
            return ofEntry((BasicRosterEntry) report);
        }
        r = ofName(report instanceof IdTag ? ((IdTag) report).getUserName()
                : report instanceof String ? (String) report : null);
        return r != null ? r : ofAddress(report);
    }

    @CheckForNull
    private TrainRecord ofName(@CheckForNull String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        TrainRecord r = manager.getByName(name);
        if (r != null) {
            return r;
        }
        String id = name.trim();
        for (TrainRecord t : manager.getRecords()) {
            if (t.getRosterEntries().stream().anyMatch(e -> id.equals(e.getId()))) {
                return t;
            }
        }
        RosterEntry entry = Roster.getDefault().getEntryForId(id);
        return entry == null ? null : ofEntry(entry);
    }

    @Nonnull
    private TrainRecord ofEntry(@Nonnull BasicRosterEntry entry) {
        TrainRecord r = manager.getByRosterEntry(entry);
        if (r == null) {
            r = manager.getByName(entry.getId());
        }
        if (r == null) {
            r = manager.newRecord(entry.getId());
            r.insertFirstRosterEntry(entry);
        }
        return r;
    }

    /**
     * The train with the loco whose address a report gives. Only RailCom says
     * whether that is a long or a short one; the number alone will do if just
     * one loco has it.
     */
    @CheckForNull
    private TrainRecord ofAddress(@Nonnull Object report) {
        LocoAddress railCom = report instanceof RailCom ? address((RailCom) report) : null;
        Integer number = railCom != null ? Integer.valueOf(railCom.getNumber()) : number(report);
        if (number == null) {
            return null;
        }
        List<TrainRecord> found = new ArrayList<>();
        for (TrainRecord r : manager.getRecords()) {
            if (railCom != null && r.getLocoAddresses().contains(railCom)) {
                return r;
            }
            if (r.getLocoAddresses().stream().anyMatch(a -> a.getNumber() == number)) {
                found.add(r);
            }
        }
        if (!found.isEmpty()) {
            return found.size() == 1 ? found.get(0) : null;
        }
        List<RosterEntry> entries = Roster.getDefault().getEntriesByDccAddress(number.toString());
        return entries.size() == 1 ? ofEntry(entries.get(0)) : null;
    }

    /** The address in a transponding or LISSY tag, or a report as text, of a loco that isn't leaving. */
    @CheckForNull
    private static Integer number(Object report) {
        String text = report instanceof String ? (String) report
                : report instanceof AddressedIdTag && !(report instanceof RailCom) ? ((IdTag) report).getTagID() : "";
        Matcher m = ADDRESS.matcher(text);
        return m.matches() ? Integer.valueOf(m.group(1)) : null;
    }

    @CheckForNull
    private static LocoAddress address(RailCom tag) {
        try {
            return tag.getDccAddress();
        } catch (NumberFormatException e) {
            return null; // it has given none, and its ID isn't one
        }
    }
}
