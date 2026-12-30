package jmri.implementation;

import java.beans.PropertyChangeListener;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BasicRosterEntry;
import jmri.Block;
import jmri.DccLocoAddress;
import jmri.IdTag;
import jmri.InvokeOnLayoutThread;
import jmri.LocoAddress;
import jmri.NamedBean;
import jmri.TrainRecord;
import jmri.beans.PropertyChangeSupport;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.ThreadingUtil;

/**
 * The default {@link TrainRecord}. Records are made by a
 * {@link jmri.TrainRecordManager}, which is told of every change of name,
 * roster entries and ID tags before it is made, so it can keep each unique.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.1
 */
public class DefaultTrainRecord extends PropertyChangeSupport implements TrainRecord {

    /**
     * What a record's manager is told before a change that must be unique
     * among the records. Each method throws IllegalArgumentException to
     * refuse the change.
     */
    public interface Registry {

        /**
         * @param record the record being renamed
         * @param name   its new name, already normalised
         * @throws IllegalArgumentException if another record has the name
         */
        void checkName(@Nonnull TrainRecord record, @Nonnull String name);

        /**
         * @param record the record being given a roster entry
         * @param entry  the roster entry
         * @throws IllegalArgumentException if another record has the entry
         */
        void checkRosterEntry(@Nonnull TrainRecord record, @Nonnull BasicRosterEntry entry);

        /**
         * @param record the record being given an ID tag
         * @param tag    the tag
         * @throws IllegalArgumentException if another record has the tag
         */
        void checkIdTag(@Nonnull TrainRecord record, @Nonnull IdTag tag);

        /**
         * Told after the record is placed or unplaced.
         *
         * @param record the record
         */
        void placementChanged(@Nonnull TrainRecord record);

        /**
         * Told after the record's roster entries, and so its loco addresses,
         * change.
         *
         * @param record the record
         */
        default void rosterEntriesChanged(@Nonnull TrainRecord record) {
        }

        /**
         * Is the loco with an address already in another train that is on
         * the layout, by its roster entry?
         *
         * @param record  the record asking
         * @param address the loco's address
         * @return true if another placed record has a roster entry with it
         * @since 5.19.4
         */
        default boolean isRosterLocoOfAnother(@Nonnull TrainRecord record, @Nonnull LocoAddress address) {
            return false;
        }

        /**
         * Told after the record is renamed.
         *
         * @param record the record
         */
        default void nameChanged(@Nonnull TrainRecord record) {
        }
    }

    /** A DCC address in full: its number, then S for a short one or L for a long one. */
    private static final Pattern ADDRESS_NAME = Pattern.compile("([1-9][0-9]{0,4})\\(([SL])\\)"); // NOI18N
    private static final int HIGHEST_SHORT_ADDRESS = 127;
    private static final int HIGHEST_LONG_ADDRESS = 10239;

    private final Registry registry;
    private String name;
    private List<BasicRosterEntry> rosterEntries = Collections.emptyList();
    private final Set<IdTag> idTags = new LinkedHashSet<>();
    private List<TrainComponent> components = Collections.singletonList(new TrainComponent(null, null));
    private Detection detection = Detection.ENTIRE_TRAIN;
    private boolean detectionSet = false;
    private List<DetectionMarker> customMarkers = null;
    private final Map<LengthSource, Double> lengths = new EnumMap<>(LengthSource.class);
    private boolean measuredConsistent = false;
    /** The lead loco's roster entry while it is listened to, for the train's usual length and detection. */
    private RosterEntry lead = null;
    /** What the lead loco's roster entry gave when last read. */
    private Double usualLength = null;
    private Detection usualDetection = null;
    private final PropertyChangeListener leadListener = e -> ThreadingUtil.runOnLayoutEventually(this::readLead);
    private boolean disposed = false;
    private final List<Block> blocks = new ArrayList<>();
    private boolean frontKnown = false;
    private Set<Block> reservedBlocks = Set.of();
    private boolean keptToReservedBlocks = false;
    private End leadingEnd = null;
    private final Deque<TrailEntry> trail = new ArrayDeque<>();
    private Confidence confidence = null;
    private final Deque<SpeedCommand> commands = new ArrayDeque<>();
    private final Deque<FunctionChange> functionChanges = new ArrayDeque<>();

    /**
     * Make a record: one component with no length, no locos, detected as
     * Entire Train.
     *
     * @param name     the train's name, already normalised and checked
     * @param registry the manager to tell of changes that must be unique
     */
    public DefaultTrainRecord(@Nonnull String name, @Nonnull Registry registry) {
        this.name = Objects.requireNonNull(name, "name");
        this.registry = Objects.requireNonNull(registry, "registry");
    }
    private final Deque<Reason> history = new ArrayDeque<>();
    private final Map<Block, Reason> blockReasons = new HashMap<>();
    private Reason confidenceReason = null;
    private boolean identifiedByValue = false;

    /**
     * Normalise a train name as for a user name.
     *
     * @param name the name given
     * @return the name to use
     * @throws IllegalArgumentException if it is empty
     */
    @Nonnull
    public static String normalizeName(@Nonnull String name) {
        String n = NamedBean.normalizeUserName(Objects.requireNonNull(name, "name"));
        if (n == null || n.isEmpty()) {
            throw new IllegalArgumentException("a train record needs a name");
        }
        return n;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public String getName() {
        return name;
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void setName(@Nonnull String name) {
        checkNotDisposed();
        String n = normalizeName(name);
        if (n.equals(this.name)) {
            return;
        }
        registry.checkName(this, n);
        String old = this.name;
        this.name = n;
        registry.nameChanged(this);
        firePropertyChange(PROPERTY_NAME, old, n);
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public BasicRosterEntry getFirstRosterEntry() {
        return rosterEntries.isEmpty() ? null : rosterEntries.get(0);
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void insertFirstRosterEntry(@Nonnull BasicRosterEntry entry) {
        Objects.requireNonNull(entry, "entry");
        checkNotDisposed();
        List<BasicRosterEntry> list = new ArrayList<>(rosterEntries);
        list.add(0, entry);
        setRosterEntries(list); // refuses an entry this record or another already has
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void removeFirstRosterEntry() {
        checkNotDisposed();
        if (rosterEntries.isEmpty()) {
            return;
        }
        setRosterEntries(rosterEntries.subList(1, rosterEntries.size()));
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<BasicRosterEntry> getRosterEntries() {
        return new ArrayList<>(rosterEntries);
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void setRosterEntries(@Nonnull List<BasicRosterEntry> entries) {
        Objects.requireNonNull(entries, "entries");
        checkNotDisposed();
        List<BasicRosterEntry> list = new ArrayList<>(entries.size());
        for (BasicRosterEntry e : entries) {
            Objects.requireNonNull(e, "entry");
            if (indexOf(list, e) >= 0) {
                throw new IllegalArgumentException("roster entry " + e.getId() + " is listed twice");
            }
            list.add(e);
        }
        if (list.equals(rosterEntries)) {
            return;
        }
        for (BasicRosterEntry e : list) {
            if (indexOf(rosterEntries, e) < 0) {
                registry.checkRosterEntry(this, e);
            }
        }
        List<BasicRosterEntry> old = getRosterEntries();
        rosterEntries = Collections.unmodifiableList(list);
        registry.rosterEntriesChanged(this);
        firePropertyChange(PROPERTY_ROSTER_ENTRIES, old, getRosterEntries());
        listenToLead();
        readLead();
    }

    /**
     * Listen to the lead loco's roster entry, and to no other.
     */
    private void listenToLead() {
        BasicRosterEntry first = disposed ? null : getFirstRosterEntry();
        if (first == lead) {
            return;
        }
        if (lead != null) {
            lead.removePropertyChangeListener(leadListener);
        }
        lead = first instanceof RosterEntry ? (RosterEntry) first : null;
        if (lead != null) {
            lead.addPropertyChangeListener(leadListener);
        }
    }

    /**
     * Read the train's usual length and detection from its lead loco's roster
     * entry, and tell of any change.
     */
    private void readLead() {
        if (disposed) {
            return;
        }
        Double length = lead == null ? null : lead.getTrainLengthMm();
        if (!Objects.equals(length, usualLength)) {
            usualLength = length;
            firePropertyChange(PROPERTY_LENGTHS, null, null);
        }
        Detection usual = lead == null ? null : lead.getTrainDetection();
        if (usual != usualDetection) {
            List<DetectionMarker> old = getMarkers();
            usualDetection = usual;
            firePropertyChange(PROPERTY_DETECTION, old, getMarkers());
        }
    }

    /**
     * @param list  roster entries
     * @param entry a roster entry
     * @return where the entry, or one with its roster ID, is in the list, or
     *         -1
     */
    private static int indexOf(List<BasicRosterEntry> list, BasicRosterEntry entry) {
        String id = entry.getId();
        for (int i = 0; i < list.size(); i++) {
            BasicRosterEntry e = list.get(i);
            if (e == entry || (id != null && id.equals(e.getId()))) {
                return i;
            }
        }
        return -1;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public Set<IdTag> getIdTags() {
        return new LinkedHashSet<>(idTags);
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void addIdTag(@Nonnull IdTag tag) {
        Objects.requireNonNull(tag, "tag");
        checkNotDisposed();
        if (idTags.contains(tag)) {
            return;
        }
        registry.checkIdTag(this, tag);
        Set<IdTag> old = getIdTags();
        idTags.add(tag);
        firePropertyChange(PROPERTY_ID_TAGS, old, getIdTags());
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void removeIdTag(@Nonnull IdTag tag) {
        Objects.requireNonNull(tag, "tag");
        checkNotDisposed();
        if (!idTags.contains(tag)) {
            return;
        }
        Set<IdTag> old = getIdTags();
        idTags.remove(tag);
        firePropertyChange(PROPERTY_ID_TAGS, old, getIdTags());
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<TrainComponent> getTrainComponents() {
        return new ArrayList<>(components);
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void setTrainComponents(@Nonnull List<TrainComponent> components) {
        Objects.requireNonNull(components, "components");
        checkNotDisposed();
        if (components.isEmpty()) {
            throw new IllegalArgumentException("a train has at least one component");
        }
        for (TrainComponent c : components) {
            Objects.requireNonNull(c, "component");
        }
        if (components.equals(this.components)) {
            return;
        }
        Double oldComponentsLength = getLength(LengthSource.TRAIN_COMPONENTS);
        List<TrainComponent> old = getTrainComponents();
        this.components = Collections.unmodifiableList(new ArrayList<>(components));
        firePropertyChange(PROPERTY_TRAIN_COMPONENTS, old, getTrainComponents());
        if (!Objects.equals(oldComponentsLength, getLength(LengthSource.TRAIN_COMPONENTS))) {
            firePropertyChange(PROPERTY_LENGTHS, null, null);
        }
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public Detection getDetection() {
        return detectionSet || usualDetection == null ? detection : usualDetection;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isDetectionSet() {
        return detectionSet || usualDetection != null;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isDetectionEntered() {
        return detectionSet;
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void clearDetection() {
        checkNotDisposed();
        List<DetectionMarker> old = getMarkers();
        detectionSet = false;
        detection = Detection.ENTIRE_TRAIN;
        customMarkers = null;
        firePropertyChange(PROPERTY_DETECTION, old, getMarkers());
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void setDetection(@Nonnull Detection detection) {
        Objects.requireNonNull(detection, "detection");
        checkNotDisposed();
        if (detection == Detection.CUSTOM) {
            throw new IllegalArgumentException("set a custom list of markers with setCustomMarkers");
        }
        List<DetectionMarker> old = getMarkers();
        boolean same = detection == getDetection();
        detectionSet = true;
        this.detection = detection;
        customMarkers = null;
        if (!same) {
            firePropertyChange(PROPERTY_DETECTION, old, getMarkers());
        }
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void setCustomMarkers(@Nonnull List<DetectionMarker> markers) {
        Objects.requireNonNull(markers, "markers");
        checkNotDisposed();
        if (markers.isEmpty()) {
            throw new IllegalArgumentException("a custom list has at least one marker");
        }
        for (DetectionMarker m : markers) {
            Objects.requireNonNull(m, "marker");
            if (m.getPlacement() == DetectionMarker.Placement.WHOLE_TRAIN) {
                throw new IllegalArgumentException("a whole-train marker is only for Entire Train");
            }
        }
        List<DetectionMarker> list = Collections.unmodifiableList(new ArrayList<>(markers));
        if (detection == Detection.CUSTOM && list.equals(customMarkers)) {
            return;
        }
        List<DetectionMarker> old = getMarkers();
        detectionSet = true;
        detection = Detection.CUSTOM;
        customMarkers = list;
        firePropertyChange(PROPERTY_DETECTION, old, getMarkers());
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<DetectionMarker> getMarkers() {
        if (detection == Detection.CUSTOM) {
            return customMarkers;
        }
        return DetectionMarker.forDetection(getDetection());
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public Double getLength(@Nonnull LengthSource source) {
        Objects.requireNonNull(source, "source");
        if (source == LengthSource.TRAIN_COMPONENTS) {
            double sum = 0;
            for (TrainComponent c : components) {
                Double l = c.getLength();
                if (l == null) {
                    return null;
                }
                sum += l;
            }
            return sum;
        }
        if (source == LengthSource.ROSTER_DEFAULT) {
            return usualLength;
        }
        return lengths.get(source);
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void setLength(@Nonnull LengthSource source, @CheckForNull Double mm) {
        Objects.requireNonNull(source, "source");
        checkNotDisposed();
        if (source == LengthSource.TRAIN_COMPONENTS) {
            throw new IllegalArgumentException("the components' length comes from the components");
        }
        if (source == LengthSource.MEASURED) {
            throw new IllegalArgumentException("set a measured length with setMeasuredLength");
        }
        if (source == LengthSource.ROSTER_DEFAULT) {
            throw new IllegalArgumentException("the train's usual length comes from its lead loco's roster entry");
        }
        checkLength(mm);
        if (Objects.equals(mm, lengths.get(source))) {
            return;
        }
        putLength(source, mm);
        firePropertyChange(PROPERTY_LENGTHS, null, null);
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void setMeasuredLength(@CheckForNull Double mm, boolean consistent) {
        checkNotDisposed();
        checkLength(mm);
        boolean c = mm != null && consistent;
        if (Objects.equals(mm, lengths.get(LengthSource.MEASURED)) && c == measuredConsistent) {
            return;
        }
        putLength(LengthSource.MEASURED, mm);
        measuredConsistent = c;
        firePropertyChange(PROPERTY_LENGTHS, null, null);
    }

    /** {@inheritDoc} */
    @Override
    public boolean isMeasuredLengthConsistent() {
        return measuredConsistent;
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public Double getHoldingLength() {
        Double longest = null;
        boolean wholeKnown = getLength(LengthSource.ENTERED) != null || getLength(LengthSource.OPERATIONS) != null
                || getLength(LengthSource.TRAIN_COMPONENTS) != null;
        for (LengthSource s : LengthSource.values()) {
            Double l = s == LengthSource.ROSTER_DEFAULT && wholeKnown ? null : getLength(s);
            if (l != null && (longest == null || l > longest)) {
                longest = l;
            }
        }
        return longest;
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public Double getPlacingLength() {
        if (measuredConsistent) {
            return lengths.get(LengthSource.MEASURED);
        }
        return getHoldingLength();
    }

    /** {@inheritDoc} */
    @Override
    public boolean isDisposed() {
        return disposed;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isPlaced() {
        return !blocks.isEmpty();
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void place(@Nonnull List<Block> blocks, boolean frontKnown, @Nonnull Reason.Rule rule) {
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(rule, "rule");
        if (rule != Reason.Rule.PLACED && rule != Reason.Rule.PLACED_BY_VALUE
                && rule != Reason.Rule.PLACED_BY_DISPATCHER && rule != Reason.Rule.PLACED_BY_OPERATOR
                && rule != Reason.Rule.RESTORED) {
            throw new IllegalArgumentException("not a rule that places: " + rule);
        }
        checkNotDisposed();
        if (blocks.isEmpty()) {
            throw new IllegalArgumentException("a train is placed in at least one Block");
        }
        if (new HashSet<>(blocks).size() != blocks.size()) {
            throw new IllegalArgumentException("a Block is given twice");
        }
        for (Block b : blocks) {
            Objects.requireNonNull(b, "block");
        }
        List<Block> old = getBlocks();
        this.blocks.clear();
        this.blocks.addAll(blocks);
        identifiedByValue = rule == Reason.Rule.PLACED_BY_VALUE;
        long now = System.nanoTime();
        Instant time = Instant.now();
        trail.clear();
        for (int i = blocks.size() - 1; i >= 0; i--) {
            addToTrail(new TrailEntry(blocks.get(i), null, null, now, time));
        }
        blockReasons.clear();
        Reason reason = null;
        for (Block b : blocks) {
            Reason r = new Reason(rule, b, null, null, List.of(), time);
            blockReasons.put(b, r);
            if (reason == null) {
                reason = r;
            }
        }
        setDirection(frontKnown, null);
        setConfidence(rule == Reason.Rule.RESTORED ? Confidence.ESTIMATED : Confidence.CONFIRMED, reason);
        firePropertyChange(PROPERTY_BLOCKS, old, getBlocks());
        addToHistory(reason);
        registry.placementChanged(this);
    }

    /** {@inheritDoc} */
    @Override
    public boolean isIdentifiedByValue() {
        return identifiedByValue;
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void unplace() {
        checkNotDisposed();
        if (blocks.isEmpty()) {
            return;
        }
        List<Block> old = getBlocks();
        Reason reason = Reason.of(Reason.Rule.UNPLACED, null);
        blocks.clear();
        blockReasons.clear();
        setDirection(false, null);
        setConfidence(null, null);
        firePropertyChange(PROPERTY_BLOCKS, old, getBlocks());
        addToHistory(reason);
        registry.placementChanged(this);
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<Block> getBlocks() {
        return new ArrayList<>(blocks);
    }

    /** {@inheritDoc} */
    @Override
    public boolean isFrontKnown() {
        return frontKnown;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public Set<Block> getReservedBlocks() {
        return reservedBlocks;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isKeptToReservedBlocks() {
        return keptToReservedBlocks;
    }

    /** {@inheritDoc} */
    @Override
    @InvokeOnLayoutThread
    public void setReservedBlocks(@Nonnull Set<Block> blocks, boolean keptToThem) {
        Set<Block> old = reservedBlocks;
        boolean wasKept = keptToReservedBlocks;
        reservedBlocks = Set.copyOf(blocks);
        keptToReservedBlocks = keptToThem && !reservedBlocks.isEmpty();
        if (wasKept != keptToReservedBlocks || !old.equals(reservedBlocks)) {
            firePropertyChange(PROPERTY_RESERVED_BLOCKS, null, getReservedBlocks());
        }
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public End getLeadingEnd() {
        return leadingEnd;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<TrailEntry> getTrail() {
        return new ArrayList<>(trail);
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public Confidence getConfidence() {
        return confidence;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<LocoAddress> getLocoAddresses() {
        List<LocoAddress> addresses = new ArrayList<>();
        if (rosterEntries.isEmpty()) {
            LocoAddress named = addressInName(name);
            if (named != null && !registry.isRosterLocoOfAnother(this, named)) {
                addresses.add(named);
            }
        }
        for (BasicRosterEntry e : rosterEntries) {
            LocoAddress a = e.getDccLocoAddress();
            if (a != null) {
                addresses.add(a);
            }
        }
        return addresses;
    }

    /**
     * @param name a train's name
     * @return the DCC address it is, written in full as
     *         {@link DccLocoAddress#toString()} writes it, such as 42(S) or
     *         1234(L); null for any other name, a number alone included: that
     *         doesn't say whether it is an address, nor a short or a long one
     */
    @CheckForNull
    private static LocoAddress addressInName(@Nonnull String name) {
        Matcher m = ADDRESS_NAME.matcher(name);
        if (!m.matches()) {
            return null;
        }
        int number = Integer.parseInt(m.group(1));
        boolean isLong = "L".equals(m.group(2)); // NOI18N
        return number > (isLong ? HIGHEST_LONG_ADDRESS : HIGHEST_SHORT_ADDRESS) ? null
                : new DccLocoAddress(number, isLong);
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<SpeedCommand> getCommands() {
        return new ArrayList<>(commands);
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<SpeedCommand> getCommands(@Nonnull LocoAddress address) {
        List<SpeedCommand> list = new ArrayList<>();
        for (SpeedCommand c : commands) {
            if (c.isFor(address)) {
                list.add(c);
            }
        }
        return list;
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public SpeedCommand getLastCommand() {
        return commands.peekLast();
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public SpeedCommand getLastCommand(@Nonnull LocoAddress address) {
        for (Iterator<SpeedCommand> i = commands.descendingIterator(); i.hasNext();) {
            SpeedCommand c = i.next();
            if (c.isFor(address)) {
                return c;
            }
        }
        return null;
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<FunctionChange> getFunctionChanges(@Nonnull LocoAddress address) {
        List<FunctionChange> list = new ArrayList<>();
        for (FunctionChange f : functionChanges) {
            if (f.isFor(address)) {
                list.add(f);
            }
        }
        return list;
    }

    /**
     * A function of one of the train's locos turned on or off. A change to
     * the state the function already has, as last heard, is not kept. Called
     * by the {@link TrainRecordSpeedWatcher}.
     *
     * @param change the change
     * @since 5.19.3
     */
    @InvokeOnLayoutThread
    void functionChanged(@Nonnull FunctionChange change) {
        if (disposed) {
            return;
        }
        for (Iterator<FunctionChange> i = functionChanges.descendingIterator(); i.hasNext();) {
            FunctionChange f = i.next();
            if (f.isFor(change.getAddress()) && f.getFunction() == change.getFunction()) {
                if (f.isOn() == change.isOn()) {
                    return;
                }
                break;
            }
        }
        functionChanges.addLast(change);
        while (functionChanges.size() > FUNCTION_CHANGES_LENGTH) {
            functionChanges.removeFirst();
        }
        firePropertyChange(PROPERTY_FUNCTION, null, change);
    }

    /**
     * A speed command, or a release, for one of the train's locos. A command
     * repeating the speed and direction of the last for the same loco is not
     * kept, unless that was a release. Called by the
     * {@link TrainRecordSpeedWatcher}.
     *
     * @param command the command
     */
    @InvokeOnLayoutThread
    void commanded(@Nonnull SpeedCommand command) {
        if (disposed) {
            return;
        }
        SpeedCommand last = getLastCommand(command.getAddress());
        if (last != null && !last.isRelease() && !command.isRelease() && command.sameSpeedAs(last)) {
            return;
        }
        if (last != null && last.isRelease() && command.isRelease()) {
            return;
        }
        commands.addLast(command);
        while (commands.size() > COMMANDS_LENGTH) {
            commands.removeFirst();
        }
        firePropertyChange(PROPERTY_COMMAND, last, command);
    }

    /**
     * The train has entered a Block at one end of the Blocks it is in,
     * perhaps through Blocks with no detector. That end leads; if the front
     * wasn't known, it is now: the end that led. Called by the
     * {@link TrainRecordWatcher}.
     *
     * @param through   the Blocks with no detector it passed through to
     *                  reach the Block, in order from the end it left; empty
     *                  if none
     * @param block     the Block entered
     * @param atFirst   true if entered at the first of {@link #getBlocks()},
     *                  false if at the last
     * @param timeNanos when, on the {@link System#nanoTime()} scale
     * @param time      when, as a wall-clock time
     * @param settled   true if it was one of several trains that could have
     *                  entered, and the Block's value named it
     */
    @InvokeOnLayoutThread
    void entered(@Nonnull List<Block> through, @Nonnull Block block, boolean atFirst, long timeNanos,
            @Nonnull Instant time, boolean settled) {
        entered(through, block, atFirst, timeNanos, time,
                settled ? Reason.Rule.SETTLED_BY_VALUE
                        : through.isEmpty() ? Reason.Rule.ENTERED : Reason.Rule.ENTERED_THROUGH_DARK);
    }

    /**
     * The train has entered a Block, for the reason given. Called by the
     * {@link TrainRecordWatcher}.
     *
     * @param through   Blocks with no detector it passed through, in order
     * @param block     the Block entered
     * @param atFirst   true if it entered at the end of its first Block
     * @param timeNanos when
     * @param time      when, as a wall-clock time
     * @param rule      why it is taken to have entered:
     *                  {@link jmri.TrainRecord.Reason.Rule#ENTERED},
     *                  {@link jmri.TrainRecord.Reason.Rule#ENTERED_THROUGH_DARK},
     *                  {@link jmri.TrainRecord.Reason.Rule#SETTLED_BY_VALUE},
     *                  {@link jmri.TrainRecord.Reason.Rule#SETTLED_BY_MOVEMENT},
     *                  {@link jmri.TrainRecord.Reason.Rule#SETTLED_BY_DIRECTION},
     *                  {@link jmri.TrainRecord.Reason.Rule#SETTLED_BY_RESERVATION},
     *                  {@link jmri.TrainRecord.Reason.Rule#ENTERED_UNEXPLAINED} or
     *                  {@link jmri.TrainRecord.Reason.Rule#SETTLED_BY_LEAVING}
     */
    @InvokeOnLayoutThread
    void entered(@Nonnull List<Block> through, @Nonnull Block block, boolean atFirst, long timeNanos,
            @Nonnull Instant time, @Nonnull Reason.Rule rule) {
        entered(through, null, block, atFirst, timeNanos, time, rule);
    }

    /**
     * The train has entered a Block through one whose detector didn't see it
     * pass, for the reason given. That Block is not added to the train's
     * Blocks: it shows empty, and its detector won't show the train leave it.
     * Called by the {@link TrainRecordWatcher}.
     *
     * @param unseen    the Block passed through, which has a detector
     * @param block     the Block entered
     * @param atFirst   true if it entered at the end of its first Block
     * @param timeNanos when
     * @param time      when, as a wall-clock time
     * @param rule      why it is taken to have entered:
     *                  {@link jmri.TrainRecord.Reason.Rule#ENTERED_UNEXPLAINED_BEYOND}
     */
    @InvokeOnLayoutThread
    void enteredPastUnseen(@Nonnull Block unseen, @Nonnull Block block, boolean atFirst, long timeNanos,
            @Nonnull Instant time, @Nonnull Reason.Rule rule) {
        entered(List.of(), unseen, block, atFirst, timeNanos, time, rule);
    }

    private void entered(@Nonnull List<Block> through, @CheckForNull Block unseen, @Nonnull Block block,
            boolean atFirst, long timeNanos, @Nonnull Instant time, @Nonnull Reason.Rule rule) {
        boolean settled = rule == Reason.Rule.SETTLED_BY_VALUE;
        if (disposed || blocks.isEmpty() || blocks.contains(block) || unseen == block
                || (unseen != null && blocks.contains(unseen))) {
            return;
        }
        for (Block b : through) {
            if (b == block || blocks.contains(b)) {
                return;
            }
        }
        List<Block> old = getBlocks();
        // the Block it came from: the reason names the one it left; the trail, the one next to the Block entered
        Block from = through.isEmpty() ? (atFirst ? blocks.get(0) : blocks.get(blocks.size() - 1))
                : through.get(through.size() - 1);
        Block trailFrom = unseen != null ? unseen : from;
        if (!frontKnown && !atFirst) {
            Collections.reverse(blocks);
            atFirst = true;
        }
        End end;
        if (atFirst) {
            for (Block b : through) {
                blocks.add(0, b);
            }
            blocks.add(0, block);
            end = End.FRONT;
        } else {
            blocks.addAll(through);
            blocks.add(block);
            end = End.REAR;
        }
        TrailEntry entry = new TrailEntry(block, trailFrom, end, timeNanos, time);
        addToTrail(entry);
        jmri.InstanceManager.getOptionalDefault(jmri.BlockPower.class).ifPresent(p -> p.trainEntered(block, timeNanos));
        if (settled) {
            identifiedByValue = true;
        }
        Reason reason = new Reason(rule, block, from, block.getSensor(), unseen != null ? List.of(unseen) : through,
                time);
        blockReasons.put(block, reason);
        for (Block b : through) {
            blockReasons.put(b, reason);
        }
        setDirection(true, end);
        setConfidence(Confidence.CONFIRMED, reason);
        firePropertyChange(PROPERTY_BLOCKS, old, getBlocks());
        firePropertyChange(PROPERTY_TRAIL, null, entry);
        addToHistory(reason);
    }

    /**
     * The train was not what showed the Block it was last taken to have
     * entered occupied: it is as it was before. Called by the
     * {@link TrainRecordWatcher}. Nothing happens if it has entered or left a
     * Block since.
     *
     * @param block      the Block
     * @param before     the Blocks it was in before, front first
     * @param frontKnown true if its front was known then
     * @param leading    the end that led then, or null
     * @param reason     why
     */
    @InvokeOnLayoutThread
    void notEntered(@Nonnull Block block, @Nonnull List<Block> before, boolean frontKnown, @CheckForNull End leading,
            @Nonnull Reason reason) {
        if (disposed || trail.isEmpty() || trail.getLast().getBlock() != block || !blocks.contains(block)
                || !blocks.containsAll(before)) {
            return;
        }
        List<Block> old = getBlocks();
        blocks.clear();
        blocks.addAll(before);
        blockReasons.keySet().retainAll(before);
        trail.removeLast();
        setDirection(frontKnown, leading);
        if (confidence == Confidence.AMBIGUOUS) {
            addToHistory(reason); // still in doubt at another Block
        } else {
            setConfidence(Confidence.CONFIRMED, reason);
        }
        firePropertyChange(PROPERTY_BLOCKS, old, getBlocks());
    }

    /**
     * The train has left a Block at one end of the Blocks it is in, while it
     * is still in others. Called by the {@link TrainRecordWatcher}.
     *
     * @param block the Block left
     * @param rule  {@link jmri.TrainRecord.Reason.Rule#LEFT};
     *              {@link jmri.TrainRecord.Reason.Rule#LEFT_DARK_BEHIND} for a Block with no
     *              detector behind one it was seen to leave; or
     *              {@link jmri.TrainRecord.Reason.Rule#LEFT_STUCK_BEHIND} for one whose
     *              detector still shows it occupied
     */
    @InvokeOnLayoutThread
    void left(@Nonnull Block block, @Nonnull Reason.Rule rule) {
        if (disposed || blocks.size() < 2) {
            return;
        }
        int i = blocks.indexOf(block);
        if (i != 0 && i != blocks.size() - 1) {
            return;
        }
        List<Block> old = getBlocks();
        blocks.remove(i);
        blockReasons.remove(block);
        firePropertyChange(PROPERTY_BLOCKS, old, getBlocks());
        addToHistory(new Reason(rule, block, null, block.getSensor(), List.of(), Instant.now()));
    }

    /**
     * Set how sure JMRI is of where the train is. Called by the
     * {@link TrainRecordWatcher}, and by placing.
     *
     * @param c      the confidence, or null when not placed
     * @param reason why; kept in the history unless it is the reason for a
     *               change of Blocks, which keeps it itself. If the
     *               confidence is unchanged, it still becomes the reason
     *               for it when it is a newer fix, or a different rule
     */
    @InvokeOnLayoutThread
    void setConfidence(@CheckForNull Confidence c, @CheckForNull Reason reason) {
        if (c == confidence) {
            if (c == null || reason == null) {
                return;
            }
            if (placesOrMoves(reason.getRule())) {
                confidenceReason = reason; // as sure as before, from a newer fix
            } else if (confidenceReason == null || confidenceReason.getRule() != reason.getRule()) {
                confidenceReason = reason; // as sure as before, for a different reason
                addToHistory(reason);
            }
            return;
        }
        Confidence old = confidence;
        confidence = c;
        confidenceReason = c == null ? null : reason;
        if (reason != null && !placesOrMoves(reason.getRule())) {
            addToHistory(reason);
        }
        firePropertyChange(PROPERTY_CONFIDENCE, old, c);
    }

    /**
     * The train has not been seen to reach the next Block in time: stalled
     * if a command to move is in force, otherwise lost. Called by its
     * manager.
     *
     * @param block     the Block it should have left
     * @param commanded true if a command to move is in force
     */
    @InvokeOnLayoutThread
    public void overdue(@Nonnull Block block, boolean commanded) {
        if (disposed || !blocks.contains(block)) {
            return;
        }
        Reason.Rule rule = commanded ? Reason.Rule.STALLED : Reason.Rule.LOST;
        setConfidence(commanded ? Confidence.STALLED : Confidence.LOST,
                new Reason(rule, block, null, block.getSensor(), List.of(), Instant.now()));
    }

    /**
     * The train has left its only Block onto track that isn't a Block: it is
     * no longer placed. A train not placed is only noted as having left
     * there. Called by its manager.
     *
     * @param block the Block it left; nothing happens if the train is placed
     *              anywhere but in that Block alone
     */
    @InvokeOnLayoutThread
    public void leftDetectedTrack(@Nonnull Block block) {
        if (disposed) {
            return;
        }
        if (blocks.isEmpty()) {
            if (getLeftDetectedTrackAt() != block) {
                addToHistory(new Reason(Reason.Rule.LEFT_ONTO_UNDETECTED, block, null, block.getSensor(),
                        List.of(), Instant.now()));
            }
            return;
        }
        if (blocks.size() != 1 || blocks.get(0) != block) {
            return;
        }
        List<Block> old = getBlocks();
        blocks.clear();
        blockReasons.clear();
        setDirection(false, null);
        setConfidence(null, null);
        firePropertyChange(PROPERTY_BLOCKS, old, getBlocks());
        addToHistory(new Reason(Reason.Rule.LEFT_ONTO_UNDETECTED, block, null, block.getSensor(), List.of(),
                Instant.now()));
        registry.placementChanged(this);
    }

    /**
     * The train, taken to have left a Block onto track that isn't a Block,
     * has been seen soon after in a Block joined to it by a set way, with no
     * other train to explain it: the detector there was slow. It is placed
     * there, its front first. Called by the {@link TrainRecordWatcher}.
     *
     * @param left  the Block it was taken to have left; nothing happens if
     *              the train is placed, or last left somewhere else
     * @param block the Block it was seen in
     * @since 5.19.3
     */
    @InvokeOnLayoutThread
    void backFromUndetected(@Nonnull Block left, @Nonnull Block block) {
        if (disposed || !blocks.isEmpty() || getLeftDetectedTrackAt() != left) {
            return;
        }
        long now = System.nanoTime();
        Instant time = Instant.now();
        Reason reason = new Reason(Reason.Rule.BACK_FROM_UNDETECTED, block, left, block.getSensor(), List.of(), time);
        List<Block> old = getBlocks();
        blocks.add(block);
        identifiedByValue = false;
        trail.clear();
        addToTrail(new TrailEntry(block, left, null, now, time));
        blockReasons.clear();
        blockReasons.put(block, reason);
        setDirection(true, null);
        setConfidence(Confidence.CONFIRMED, reason);   // kept in the history there
        firePropertyChange(PROPERTY_BLOCKS, old, getBlocks());
        registry.placementChanged(this);
    }

    private static final Set<Reason.Rule> PLACING_OR_MOVING = EnumSet.of(Reason.Rule.PLACED,
            Reason.Rule.PLACED_BY_VALUE, Reason.Rule.PLACED_BY_DISPATCHER, Reason.Rule.PLACED_BY_OPERATOR,
            Reason.Rule.RESTORED, Reason.Rule.UNPLACED,
            Reason.Rule.ENTERED, Reason.Rule.ENTERED_THROUGH_DARK, Reason.Rule.SETTLED_BY_VALUE);

    /**
     * @param rule a reason's rule
     * @return true if it places the train or moves it from Block to Block
     */
    private static boolean placesOrMoves(Reason.Rule rule) {
        return PLACING_OR_MOVING.contains(rule) || rule == Reason.Rule.SETTLED_BY_MOVEMENT
                || rule == Reason.Rule.SETTLED_BY_DIRECTION || rule == Reason.Rule.SETTLED_BY_RESERVATION
                || rule == Reason.Rule.ENTERED_UNEXPLAINED
                || rule == Reason.Rule.ENTERED_UNEXPLAINED_BEYOND
                || rule == Reason.Rule.SETTLED_BY_LEAVING;
    }

    private void addToHistory(@CheckForNull Reason reason) {
        if (reason == null) {
            return;
        }
        history.addFirst(reason);
        while (history.size() > HISTORY_LENGTH) {
            history.removeLast();
        }
        firePropertyChange(PROPERTY_HISTORY, null, reason);
    }

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<Reason> getHistory() {
        return new ArrayList<>(history);
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public Reason getReason(@Nonnull Block block) {
        return blocks.contains(block) ? blockReasons.get(block) : null;
    }

    /** {@inheritDoc} */
    @Override
    @CheckForNull
    public Reason getConfidenceReason() {
        return confidenceReason;
    }

    /**
     * Keep the end that led before the train was taken to have entered a
     * Block behind it: its rear seen again, not a reversal. Called by the
     * {@link TrainRecordWatcher}.
     *
     * @param leading the end that led
     */
    @InvokeOnLayoutThread
    void keepLeadingEnd(@Nonnull End leading) {
        setDirection(frontKnown, leading);
    }

    private void setDirection(boolean frontKnown, End leading) {
        if (frontKnown == this.frontKnown && leading == leadingEnd) {
            return;
        }
        this.frontKnown = frontKnown;
        this.leadingEnd = leading;
        firePropertyChange(PROPERTY_DIRECTION, null, null);
    }

    private void addToTrail(TrailEntry e) {
        trail.addLast(e);
        while (trail.size() > TRAIL_LENGTH) {
            trail.removeFirst();
        }
    }

    /**
     * Dispose of the record, so it can't be changed. Called by its manager
     * when the record is removed.
     */
    @InvokeOnLayoutThread
    public void dispose() {
        disposed = true;
        listenToLead();
    }

    @Override
    public String toString() {
        return name;
    }

    private void putLength(LengthSource source, Double mm) {
        if (mm == null) {
            lengths.remove(source);
        } else {
            lengths.put(source, mm);
        }
    }

    private static void checkLength(Double mm) {
        if (mm != null && !(mm > 0)) {
            throw new IllegalArgumentException("a length must be more than 0: " + mm);
        }
    }

    private void checkNotDisposed() {
        if (disposed) {
            throw new IllegalStateException("train record " + name + " has been disposed");
        }
    }
}
