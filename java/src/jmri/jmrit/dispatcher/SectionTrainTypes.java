package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nonnull;

import jmri.Section;

/**
 * The train types a Section is not for: Dispatcher does not allocate the
 * Section to an Active Train of any of them. Kept as a property of the
 * Section, so it is saved with it; a Section with none set is for every
 * train, as before.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public final class SectionTrainTypes {

    /** The Section property holding the train types, as a comma-separated list of numbers. */
    public static final String PROPERTY = "dispatcher.NotForTrainTypes"; // NOI18N

    /** The train types, in the order they are listed. */
    static final int[] TYPES = {ActiveTrain.LOCAL_PASSENGER, ActiveTrain.LOCAL_FREIGHT,
        ActiveTrain.THROUGH_PASSENGER, ActiveTrain.THROUGH_FREIGHT, ActiveTrain.EXPRESS_PASSENGER,
        ActiveTrain.EXPRESS_FREIGHT, ActiveTrain.MOW};

    private SectionTrainTypes() {
    }

    /**
     * @return the train types a Section can be closed to, in order
     */
    @Nonnull
    public static int[] getTypes() {
        return TYPES.clone();
    }

    /**
     * @param type a train type, such as {@link ActiveTrain#MOW}
     * @return its name, as Dispatcher shows it
     */
    @Nonnull
    public static String getName(int type) {
        switch (type) {
            case ActiveTrain.LOCAL_PASSENGER:
                return Bundle.getMessage("LOCAL_PASSENGER");
            case ActiveTrain.LOCAL_FREIGHT:
                return Bundle.getMessage("LOCAL_FREIGHT");
            case ActiveTrain.THROUGH_PASSENGER:
                return Bundle.getMessage("THROUGH_PASSENGER");
            case ActiveTrain.THROUGH_FREIGHT:
                return Bundle.getMessage("THROUGH_FREIGHT");
            case ActiveTrain.EXPRESS_PASSENGER:
                return Bundle.getMessage("EXPRESS_PASSENGER");
            case ActiveTrain.EXPRESS_FREIGHT:
                return Bundle.getMessage("EXPRESS_FREIGHT");
            case ActiveTrain.MOW:
                return Bundle.getMessage("MOW");
            default:
                return "";
        }
    }

    /**
     * The train types a Section is not for. Only the types in the Section's
     * Add/Edit window count: a train with no type ({@link ActiveTrain#NONE})
     * is never barred.
     *
     * @param s a Section
     * @return the train types it is not for; empty if it is for all
     */
    @Nonnull
    public static Set<Integer> getNotFor(@Nonnull Section s) {
        Set<Integer> types = new LinkedHashSet<>();
        Object value = s.getProperty(PROPERTY);
        if (value == null) {
            return types;
        }
        for (String part : value.toString().split(",")) {
            try {
                int type = Integer.parseInt(part.trim());
                if (isType(type)) {
                    types.add(type);
                }
            } catch (NumberFormatException e) {
                // not a type: ignore it
            }
        }
        return types;
    }

    private static boolean isType(int type) {
        for (int t : TYPES) {
            if (t == type) {
                return true;
            }
        }
        return false;
    }

    /**
     * Set the train types a Section is not for.
     *
     * @param s     the Section
     * @param types the types; empty for all trains
     */
    public static void setNotFor(@Nonnull Section s, @Nonnull Set<Integer> types) {
        if (types.isEmpty()) {
            s.removeProperty(PROPERTY);
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int t : types) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(t);
        }
        s.setProperty(PROPERTY, sb.toString());
    }

    /**
     * @param s     a Section
     * @param train an Active Train
     * @return true if the Section is not for the train's type
     */
    public static boolean isClosedTo(@Nonnull Section s, @Nonnull ActiveTrain train) {
        return getNotFor(s).contains(train.getTrainType());
    }

    /**
     * The choices for the next Section that a train may take: a Section and
     * its alternates, without those not for the train's type, so Dispatcher
     * routes the train through an alternate. If none of them is for the train,
     * all are returned, and the allocation is refused as for a single Section.
     *
     * @param choices a Section and its alternates, in the Transit's order
     * @param train   the Active Train
     * @return the choices the train may take, in the same order
     */
    @Nonnull
    public static List<Section> openTo(@Nonnull List<Section> choices, @Nonnull ActiveTrain train) {
        List<Section> open = new ArrayList<>();
        for (Section s : choices) {
            if (!isClosedTo(s, train)) {
                open.add(s);
            }
        }
        return open.isEmpty() ? choices : open;
    }
}
