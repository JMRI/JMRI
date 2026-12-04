package jmri.managers.configurexml;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BasicRosterEntry;
import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.Manager;
import jmri.TrainRecord;
import jmri.TrainRecord.Detection;
import jmri.TrainRecord.DetectionMarker;
import jmri.TrainRecord.LengthSource;
import jmri.TrainRecord.TrainComponent;
import jmri.TrainRecordManager;
import jmri.configurexml.AbstractXmlAdapter;
import jmri.jmrit.roster.Roster;

import org.jdom2.Element;

/**
 * Stores train records with the panel file, and loads them back.
 * <p>
 * What is stored is what was entered or learned for each train: its name,
 * the roster entries of its locos (lead loco first), its ID tags, its
 * components, its detection (with its markers, for a Custom list), its
 * entered length, and its measured length with whether it is consistent.
 * Lengths worked out from other sources (the roster, Operations, the
 * components) are not stored, as they are worked out again.
 * <p>
 * Where a train is, and what it was doing (its trail, how sure JMRI is of
 * it, its speed commands, its history) are not stored with the panel: the
 * panel file is written only when it is stored, so a position kept there
 * would be where the train was then. Where each train was at the end of a
 * session is kept by {@link jmri.jmrit.trainrecord.TrainPositionsFile}.
 * <p>
 * A record that already exists when the panel loads, such as one made from
 * a Block's value, is given what the file holds and keeps its place.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class DefaultTrainRecordManagerXml extends AbstractXmlAdapter {

    static final String TRAIN_RECORDS = "trainrecords"; // NOI18N
    static final String TRAIN_RECORD = "trainrecord"; // NOI18N
    static final String NAME = "name"; // NOI18N
    static final String LOCO = "loco"; // NOI18N
    static final String ROSTER = "roster"; // NOI18N
    static final String ID_TAG = "idtag"; // NOI18N
    static final String COMPONENT = "component"; // NOI18N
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

    /**
     * Store the records of a manager.
     *
     * @param o the {@link TrainRecordManager}
     * @return the element, or null if there are no records
     */
    @Override
    @CheckForNull
    public Element store(Object o) {
        TrainRecordManager manager = (TrainRecordManager) o;
        List<TrainRecord> records = manager.getRecords();
        if (records.isEmpty()) {
            return null; // nothing to store
        }
        Element e = new Element(TRAIN_RECORDS);
        e.setAttribute("class", getClass().getName()); // NOI18N
        for (TrainRecord r : records) {
            e.addContent(store(r));
        }
        return e;
    }

    @Nonnull
    static Element store(@Nonnull TrainRecord r) {
        Element e = new Element(TRAIN_RECORD);
        e.setAttribute(NAME, r.getName());
        e.setAttribute(DETECTION, r.getDetection().name());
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
     * Load the records into the default {@link TrainRecordManager}.
     *
     * @param shared  the stored element
     * @param perNode not used
     * @return true
     */
    @Override
    public boolean load(@Nonnull Element shared, Element perNode) {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        for (Element e : shared.getChildren(TRAIN_RECORD)) {
            try {
                load(manager, e);
            } catch (IllegalArgumentException ex) {
                log.warn("Train record \"{}\" not loaded: {}", e.getAttributeValue(NAME), ex.getMessage());
            }
        }
        return true;
    }

    static void load(@Nonnull TrainRecordManager manager, @Nonnull Element e) {
        String name = e.getAttributeValue(NAME);
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("no name");
        }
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

        List<TrainComponent> components = new ArrayList<>();
        for (Element ce : e.getChildren(COMPONENT)) {
            components.add(new TrainComponent(ce.getAttributeValue(NAME), number(ce, LENGTH),
                    number(ce, FRONT_OVERHANG), number(ce, REAR_OVERHANG)));
        }
        if (!components.isEmpty()) {
            r.setTrainComponents(components);
        }

        Detection detection = detection(e.getAttributeValue(DETECTION));
        if (detection == Detection.CUSTOM) {
            List<DetectionMarker> markers = new ArrayList<>();
            for (Element me : e.getChildren(MARKER)) {
                markers.add(marker(me));
            }
            r.setCustomMarkers(markers);
        } else {
            r.setDetection(detection);
        }

        Double entered = number(e, ENTERED_LENGTH);
        if (entered != null) {
            r.setLength(LengthSource.ENTERED, entered);
        }
        Double measured = number(e, MEASURED_LENGTH);
        if (measured != null) {
            r.setMeasuredLength(measured, "yes".equals(e.getAttributeValue(MEASURED_CONSISTENT))); // NOI18N
        }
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

    /**
     * Not used: the records are loaded by {@link #load(Element, Element)}.
     *
     * @param element not used
     * @param o       not used
     */
    @Override
    public void load(Element element, Object o) {
        log.error("load(Element, Object) called unexpectedly");
    }

    @Override
    public int loadOrder() {
        return Manager.TRAINRECORDS;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DefaultTrainRecordManagerXml.class);
}
