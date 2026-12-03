package jmri.jmrit.display.layoutEditor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.SignalMast;
import jmri.SignalMastLogic;
import jmri.SignalMastLogicManager;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.trainrecord.SetUpCheck;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Kind;

import org.openide.util.lookup.ServiceProvider;

/**
 * Set-up checks of signal masts that Signal Mast Logic relies on Layout
 * Editor to place, but that Layout Editor can't place on the track, listed
 * with train tracking's own:
 * <ul>
 * <li>such a mast shown on a Layout Editor panel but not set at a block
 * boundary, turnout, crossing, slip, turntable or traverser on it;</li>
 * <li>such a mast not shown on, or set on the track of, any Layout Editor
 * panel.</li>
 * </ul>
 * Signal Mast Logic using Layout Editor details then can't find the Blocks and
 * turnouts between its masts, which otherwise only shows as errors in the log
 * or a signal that never clears. A mast that no Signal Mast Logic uses that
 * way, such as one set by Logix, needn't be on the track and isn't reported.
 * They only read; each finding says what is wrong, for the user to decide.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = SetUpCheck.class)
public class SignalMastOffTrackCheck implements SetUpCheck {

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<Finding> check() {
        List<Finding> found = new ArrayList<>();
        Set<LayoutEditor> panels = InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class);
        if (panels.isEmpty()) {
            return found;
        }
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        for (SignalMast mast : mastsLogicPlacesByLayoutEditor()) {
            boolean onTrack = false;
            List<LayoutEditor> shownOn = new ArrayList<>();
            for (LayoutEditor panel : panels) {
                if (lbm.getFacingBlockByNamedBean(mast, panel) != null) {
                    onTrack = true;
                    break;
                }
                if (panel.containsSignalMast(mast)) {
                    shownOn.add(panel);
                }
            }
            if (onTrack) {
                continue;
            }
            if (shownOn.isEmpty()) {
                found.add(new Finding(Kind.SIGNAL_MAST_OFF_TRACK, mast, List.of(),
                        Bundle.getMessage("CheckMastLogicOffTrack", mast.getDisplayName())));
            }
            for (LayoutEditor panel : shownOn) {
                found.add(new Finding(Kind.SIGNAL_MAST_OFF_TRACK, mast, List.of(),
                        Bundle.getMessage("CheckMastIconOffTrack", mast.getDisplayName(), panel.getLayoutName())));
            }
        }
        return found;
    }

    /**
     * The masts at either end of Signal Mast Logic that uses Layout Editor
     * details, in the order of the logic.
     */
    private static Set<SignalMast> mastsLogicPlacesByLayoutEditor() {
        Set<SignalMast> masts = new LinkedHashSet<>();
        for (SignalMastLogic sml : InstanceManager.getDefault(SignalMastLogicManager.class).getSignalMastLogicList()) {
            SignalMast source = sml.getSourceMast();
            for (SignalMast dest : sml.getDestinationList()) {
                if (sml.useLayoutEditor(dest)) {
                    if (source != null) {
                        masts.add(source);
                    }
                    masts.add(dest);
                }
            }
        }
        return masts;
    }
}
