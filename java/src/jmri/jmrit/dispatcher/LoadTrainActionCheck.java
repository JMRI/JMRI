package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.Transit;
import jmri.TransitManager;
import jmri.TransitSection;
import jmri.TransitSectionAction;

/**
 * Finds, as an automatic train is created, the Load Train actions of its
 * Transit that can't load a train.
 * <p>
 * A Load Train action names a train info file, and the file names the Transit
 * its train runs. Each is typed or picked by the user, and nothing links
 * them: a train info file that is renamed or deleted, or a Transit that is,
 * leaves the action naming something that is no longer there. That shows only
 * when the action runs, at the end of a trip, as an error and no next train.
 * <p>
 * Two faults are found: the action's train info file is not in the train
 * info folder, and the file names a Transit that does not exist (a file for
 * an ad hoc Transit, which Dispatcher makes when the train starts, names
 * none).
 * <p>
 * This only finds and words the warnings; {@link AutoTrainAction} logs them.
 * Nothing about how the train runs changes.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
final class LoadTrainActionCheck {

    private LoadTrainActionCheck() {
    }

    /**
     * Check a train's Transit against the train info folder.
     *
     * @param transit the Transit the train runs
     * @return a warning for each Load Train action that can't load a train,
     *         in the Transit's order, each worded to follow the train's name
     *         and a colon; empty when all can
     */
    @Nonnull
    static List<String> check(@Nonnull Transit transit) {
        return check(transit, new TrainInfoFile());
    }

    /**
     * Check a train's Transit against a folder of train info files.
     *
     * @param transit the Transit the train runs
     * @param files   the train info folder
     * @return a warning for each Load Train action that can't load a train,
     *         in the Transit's order, each worded to follow the train's name
     *         and a colon; empty when all can
     */
    @Nonnull
    static List<String> check(@Nonnull Transit transit, @Nonnull TrainInfoFile files) {
        List<String> warnings = new ArrayList<>();
        Set<String> names = null; // the folder is read only if the Transit has a Load Train action
        for (TransitSection ts : transit.getTransitSectionList()) {
            for (TransitSectionAction action : ts.getTransitSectionActionList()) {
                if (action.getWhatCode() != TransitSectionAction.LOADTRAININFO) {
                    continue;
                }
                if (names == null) {
                    names = new HashSet<>(Arrays.asList(files.getTrainInfoFileNames()));
                }
                String file = action.getStringWhat();
                String section = ts.getSection() != null ? ts.getSection().getDisplayName() : ts.getSectionName();
                String where = "the Load Train action in Section " + section
                        + " of Transit " + transit.getDisplayName();
                if (!names.contains(file)) {
                    warnings.add(where + " names train info file \"" + file
                            + "\", which is not in the train info folder. No train will be loaded there.");
                    continue;
                }
                String missing = missingTransit(files, file);
                if (missing != null) {
                    warnings.add(where + " loads train info file \"" + file + "\", " + missing
                            + ". No train will be loaded there.");
                }
            }
        }
        return warnings;
    }

    /**
     * @return what is wrong with the Transit a train info file names, or
     *         null if nothing is
     */
    private static String missingTransit(TrainInfoFile files, String file) {
        TrainInfo info;
        try {
            info = files.readTrainInfo(file);
        } catch (org.jdom2.JDOMException | java.io.IOException ex) {
            return "which can't be read (" + ex.getMessage() + ")";
        }
        if (info == null || info.getDynamicTransit()) {
            return null;
        }
        // as DispatcherFrame.loadTrainFromTrainInfo finds the Transit
        String transit = info.getTransitId();
        if (transit == null || InstanceManager.getDefault(TransitManager.class).getTransit(transit) == null) {
            return "which names Transit \"" + transit + "\", and there is no such Transit";
        }
        return null;
    }
}
