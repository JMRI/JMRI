package jmri.jmrit.operations.automation.actions;

import jmri.InstanceManager;
import jmri.jmrit.operations.trains.TrainManager;

public class RunSelectedTrainsAction extends Action {

    private static final int _code = ActionCodes.RUN_SELECTED_TRAINS;

    @Override
    public int getCode() {
        return _code;
    }

    @Override
    public String getName() {
        return Bundle.getMessage("RunSelectedTrains");
    }

    @Override
    public void doAction() {
        if (getAutomationItem() != null) {
            TrainManager trainManager = InstanceManager.getDefault(TrainManager.class);
            setRunning(true);
            finishAction(trainManager.runSelectedTrains(trainManager.getTrainsByTimeList()));
        }
    }

    @Override
    public void cancelAction() {
        // no cancel for this action
    }

}
