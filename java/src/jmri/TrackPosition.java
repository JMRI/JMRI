package jmri;

import java.util.Objects;
import java.util.Optional;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.Immutable;

/**
 * A place on the track: a distance into a Block, measured from the end of it
 * next to a neighbouring Block, or from the end of the track. A detector that
 * sees a train at one point, such as a stopping sensor, an infra-red beam or a
 * reed switch, can be given its place on the track with
 * {@link #setOn(NamedBean)}; it is kept as properties of the bean, so it is
 * saved with it in the panel file.
 * <p>
 * The Blocks are kept by system name, so a position read back names the
 * Blocks that exist then; one whose Block no longer exists is not read.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@Immutable
public final class TrackPosition {

    /** The property holding the Block's system name. */
    public static final String PROPERTY_BLOCK = "TrackPositionBlock"; // NOI18N
    /** The property holding the system name of the Block it is measured from, empty for the end of the track. */
    public static final String PROPERTY_FROM = "TrackPositionFrom"; // NOI18N
    /** The property holding the distance, in mm, as a number. */
    public static final String PROPERTY_MM = "TrackPositionMm"; // NOI18N

    private final Block block;
    @CheckForNull
    private final Block from;
    private final double mm;

    /**
     * @param block the Block the place is in
     * @param from  the neighbouring Block whose end it is measured from, or
     *              null for the end of the track
     * @param mm    how far into the Block, mm; 0 or more
     * @throws IllegalArgumentException if the distance is less than 0, or
     *                                  {@code from} is the Block itself
     */
    public TrackPosition(@Nonnull Block block, @CheckForNull Block from, double mm) {
        this.block = Objects.requireNonNull(block);
        if (from == block) {
            throw new IllegalArgumentException("measured from the Block itself");
        }
        if (!(mm >= 0.0)) {
            throw new IllegalArgumentException("a distance of 0 or more");
        }
        this.from = from;
        this.mm = mm;
    }

    /**
     * @return the Block the place is in
     */
    @Nonnull
    public Block getBlock() {
        return block;
    }

    /**
     * @return the neighbouring Block whose end it is measured from, or null
     *         for the end of the track
     */
    @CheckForNull
    public Block getFrom() {
        return from;
    }

    /**
     * @return how far into the Block, mm
     */
    public double getMm() {
        return mm;
    }

    /**
     * The place on the track a bean has been given.
     *
     * @param bean the bean, such as a sensor
     * @return its place, or empty if it has none, or its Blocks no longer
     *         exist
     */
    @Nonnull
    public static Optional<TrackPosition> of(@Nonnull NamedBean bean) {
        Object b = bean.getProperty(PROPERTY_BLOCK);
        Object f = bean.getProperty(PROPERTY_FROM);
        Object d = bean.getProperty(PROPERTY_MM);
        if (b == null || d == null) {
            return Optional.empty();
        }
        BlockManager blocks = InstanceManager.getDefault(BlockManager.class);
        Block block = blocks.getBySystemName(b.toString());
        String fromName = (f == null) ? "" : f.toString();
        Block from = fromName.isEmpty() ? null : blocks.getBySystemName(fromName);
        if (block == null || (!fromName.isEmpty() && from == null) || from == block) {
            return Optional.empty();
        }
        double mm;
        try {
            mm = Double.parseDouble(d.toString());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        return mm >= 0.0 ? Optional.of(new TrackPosition(block, from, mm)) : Optional.empty();
    }

    /**
     * Give a bean this place on the track.
     *
     * @param bean the bean
     */
    public void setOn(@Nonnull NamedBean bean) {
        bean.setProperty(PROPERTY_BLOCK, block.getSystemName());
        bean.setProperty(PROPERTY_FROM, from == null ? "" : from.getSystemName());
        bean.setProperty(PROPERTY_MM, Double.toString(mm)); // Java's own format, as stored numbers are
    }

    /**
     * Take a bean's place on the track away.
     *
     * @param bean the bean
     */
    public static void clearOn(@Nonnull NamedBean bean) {
        bean.removeProperty(PROPERTY_BLOCK);
        bean.removeProperty(PROPERTY_FROM);
        bean.removeProperty(PROPERTY_MM);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof TrackPosition)) {
            return false;
        }
        TrackPosition p = (TrackPosition) o;
        return p.block == block && p.from == from && Double.compare(p.mm, mm) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(block, from, mm);
    }

    @Override
    public String toString() {
        return block.getDisplayName() + " " + mm + " mm from " + (from == null ? "the end of the track" : from.getDisplayName());
    }
}
