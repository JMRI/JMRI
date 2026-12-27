package jmri.jmrit.trainrecord;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BasicRosterEntry;
import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Detection;
import jmri.TrainRecord.DetectionMarker;
import jmri.TrainRecord.LengthSource;
import jmri.TrainRecord.TrainComponent;
import jmri.TrainRecordManager;
import jmri.jmrit.roster.Roster;

import org.jdom2.Element;

/**
 * The XML form of one train record, for {@link TrainRecordsFile}.
 * <p>
 * What is kept is what was entered or learned for the train: its name, the
 * roster entries of its locos (lead loco first), its ID tags, its
 * components, its detection (with its markers, for a Custom list), its
 * entered length, and its measured length with whether it is consistent.
 * Lengths worked out from other sources (the roster, Operations, the
 * components) are not kept, as they are worked out again. Where the train is
 * is kept by {@link TrainRecordsFile} beside it.
 * <p>
 * A record that already exists when the file is read, such as one made from
 * a Block's value, is given what the file holds and keeps its place.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class TrainRecordXml {

    static final String TRAIN_RECORD = "trainrecord"; // NOI18N
    static final String NAME = "name"; // NOI18N
    static final String LOCO = "loco"; // NOI18N
    static final String ROSTER = "roster"; // NOI18N
    static final String ID_TAG = "idtag"; // NOI18N
    static final String COMPONENT = "component"; // NOI18N
    static final String LEFT_STANDING_BY = "leftStandingBy"; // NOI18N
    static final String LENGTH = "length"; // NOI18N
    static final String FRONT_OVERHANG = "frontOverhang"; // NOI18N
    static final String REAR_OVERHANG = "rearOverhang"; // NOI18N
    static final String DETECTION = "detection"; // NOI18N
    static final String MARKER = "marker"; // NOI18N
    static final String PLACEMENT = "placement"; // NOI18N
    static final String OFFSET = "offset"; // NOI18N
    static final String ENTERED_LENGTH = "enteredLength"; // NOI18N
    static final String MEASURED_LENGTH = "measuredLength"; // NOI18N
    static final String MEASURED_CONSISTENT = "measuredConsistent"; // NOI18N

    private TrainRecordXml() {
    }

    /**
     * @param r a record
     * @return its element, without where the train is
     */
    @Nonnull
    static Element store(@Nonnull TrainRecord r) {
        Element e = new Element(TRAIN_RECORD);
        e.setAttribute(NAME, r.getName());
        if (r.isDetectionSet()) {
            e.setAttribute(DETECTION, r.getDetection().name());
        }
        if (r.getLeftStandingBy() != null) {
            e.setAttribute(LEFT_STANDING_BY, r.getLeftStandingBy());
        }
        Double entered = r.getLength(LengthSource.ENTERED);
        if (entered != null) {
            e.setAttribute(ENTERED_LENGTH, Double.toString(entered));
        }
        Double measured = r.getLength(LengthSource.MEASURED);
        if (measured != null) {
            e.setAttribute(MEASURED_LENGTH, Double.toString(measured));
            e.setAttribute(MEASURED_CONSISTENT, r.isMeasuredLengthConsistent() ? "yes" : "no"); // NOI18N
        }
        for (BasicRosterEntry entry : r.getRosterEntries()) {
            if (entry.getId() != null) {
                e.addContent(new Element(LOCO).setAttribute(ROSTER, entry.getId()));
            }
        }
        for (IdTag t : r.getIdTags()) {
            e.addContent(new Element(ID_TAG).setText(t.getSystemName()));
        }
        for (TrainComponent c : r.getTrainComponents()) {
            Element ce = new Element(COMPONENT);
            if (!c.getName().isEmpty()) {
                ce.setAttribute(NAME, c.getName());
            }
            setNumber(ce, LENGTH, c.getLength());
            setNumber(ce, FRONT_OVERHANG, c.getFrontOverhang());
            setNumber(ce, REAR_OVERHANG, c.getRearOverhang());
            e.addContent(ce);
        }
        if (r.getDetection() == Detection.CUSTOM) {
            for (DetectionMarker m : r.getMarkers()) {
                Element me = new Element(MARKER);
                me.setAttribute(PLACEMENT, m.getPlacement().name());
                setNumber(me, OFFSET, m.getOffset());
                setNumber(me, LENGTH, m.getLength());
                e.addContent(me);
            }
        }
        return e;
    }

    private static void setNumber(Element e, String name, @CheckForNull Double value) {
        if (value != null) {
            e.setAttribute(name, value.toString());
        }
    }

    /**
     * Make the record an element describes, or give an existing record of
     * that name what it holds.
     *
     * @param manager the manager
     * @param e       the element
     * @return the record
     * @throws IllegalArgumentException if the element has no name, or a value
     *                                  that can't be read
     */
    @Nonnull
    static TrainRecord load(@Nonnull TrainRecordManager manager, @Nonnull Element e) {
        String name = e.getAttributeValue(NAME);
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("no name");
        }
        // everything that can't be read stops it here, before a record is made or changed
        List<TrainComponent> components = new ArrayList<>();
        for (Element ce : e.getChildren(COMPONENT)) {
            components.add(new TrainComponent(ce.getAttributeValue(NAME), number(ce, LENGTH),
                    number(ce, FRONT_OVERHANG), number(ce, REAR_OVERHANG)));
        }
        Detection detection = detection(e.getAttributeValue(DETECTION));
        List<DetectionMarker> markers = new ArrayList<>();
        if (detection == Detection.CUSTOM) {
            for (Element me : e.getChildren(MARKER)) {
                markers.add(marker(me));
            }
            if (markers.isEmpty() || markers.stream()
                    .anyMatch(m -> m.getPlacement() == DetectionMarker.Placement.WHOLE_TRAIN)) {
                throw new IllegalArgumentException("a Custom list needs markers, none of them the whole train");
            }
        }
        Double entered = number(e, ENTERED_LENGTH);
        Double measured = number(e, MEASURED_LENGTH);

        TrainRecord r = manager.getByName(name);
        if (r == null) {
            r = manager.newRecord(name);
        }

        List<BasicRosterEntry> entries = new ArrayList<>(r.getRosterEntries());
        for (Element le : e.getChildren(LOCO)) {
            String id = le.getAttributeValue(ROSTER);
            BasicRosterEntry entry = id == null ? null : Roster.getDefault().getEntryForId(id);
            if (entry == null) {
                log.warn("Train record \"{}\": no roster entry \"{}\"", name, id);
            } else if (!contains(entries, entry)) {
                TrainRecord other = manager.getByRosterEntry(entry);
                if (other != null && other != r) {
                    log.warn("Train record \"{}\": roster entry \"{}\" already belongs to \"{}\"", name, id,
                            other.getName());
                } else {
                    entries.add(entry);
                }
            }
        }
        r.setRosterEntries(entries);

        for (Element te : e.getChildren(ID_TAG)) {
            IdTag tag = InstanceManager.getDefault(IdTagManager.class).getBySystemName(te.getTextTrim());
            if (tag == null) {
                log.warn("Train record \"{}\": no ID tag \"{}\"", name, te.getTextTrim());
            } else if (!r.getIdTags().contains(tag)) {
                TrainRecord other = manager.getByIdTag(tag);
                if (other != null && other != r) {
                    log.warn("Train record \"{}\": ID tag \"{}\" already belongs to \"{}\"", name,
                            tag.getSystemName(), other.getName());
                } else {
                    r.addIdTag(tag);
                }
            }
        }

        if (r.getRosterEntries().isEmpty()) {
            r.setLeftStandingBy(e.getAttributeValue(LEFT_STANDING_BY));
        }
        if (!components.isEmpty()) {
            r.setTrainComponents(components);
        }
        if (detection == Detection.CUSTOM) {
            r.setCustomMarkers(markers);
        } else if (e.getAttribute(DETECTION) != null) {
            r.setDetection(detection);
        }
        if (entered != null) {
            r.setLength(LengthSource.ENTERED, entered);
        }
        if (measured != null) {
            r.setMeasuredLength(measured, "yes".equals(e.getAttributeValue(MEASURED_CONSISTENT))); // NOI18N
        }
        return r;
    }

    private static boolean contains(List<BasicRosterEntry> entries, BasicRosterEntry entry) {
        for (BasicRosterEntry e : entries) {
            if (e == entry || (entry.getId() != null && entry.getId().equals(e.getId()))) {
                return true;
            }
        }
        return false;
    }

    @Nonnull
    private static Detection detection(@CheckForNull String s) {
        if (s == null) {
            return Detection.ENTIRE_TRAIN;
        }
        try {
            return Detection.valueOf(s);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("unknown detection \"" + s + "\"", ex);
        }
    }

    @Nonnull
    private static DetectionMarker marker(@Nonnull Element me) {
        DetectionMarker.Placement p;
        try {
            p = DetectionMarker.Placement.valueOf(me.getAttributeValue(PLACEMENT, ""));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("unknown marker placement \"" + me.getAttributeValue(PLACEMENT)
                    + "\"", ex);
        }
        Double length = number(me, LENGTH);
        switch (p) {
            case WHOLE_TRAIN:
                return DetectionMarker.wholeTrain();
            case FRONT:
                return DetectionMarker.front(length);
            case REAR:
                return DetectionMarker.rear(length);
            case OFFSET:
            default:
                return DetectionMarker.atOffset(number(me, OFFSET), length);
        }
    }

    @CheckForNull
    private static Double number(@Nonnull Element e, @Nonnull String name) {
        String s = e.getAttributeValue(name);
        if (s == null) {
            return null;
        }
        try {
            return Double.valueOf(s);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(name + " \"" + s + "\" isn't a number", ex);
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainRecordXml.class);
}
