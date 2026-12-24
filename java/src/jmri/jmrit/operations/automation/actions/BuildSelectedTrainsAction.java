package jmri.jmrit.operations.automation.actions;

import jmri.InstanceManager;
import jmri.jmrit.operations.trains.TrainManager;

public class BuildSelectedTrainsAction extends Action {

    private static final int _code = ActionCodes.BUILD_SELECTED_TRAINS;

    @Override
    public int getCode() {
        return _code;
    }

    @Override
    public String getName() {
        return Bundle.getMessage("BuildSelectedTrains");
    }

    @Override
    public void doAction() {
        if (getAutomationItem() != null) {
            TrainManager trainManager = InstanceManager.getDefault(TrainManager.class);
            trainManager.buildSelectedTrains(trainManager.getTrainsByTimeList());
            setRunning(true);
            finishAction(true);
        }
    }

    @Override
    public void cancelAction() {
        // no cancel for this action
    }

}
