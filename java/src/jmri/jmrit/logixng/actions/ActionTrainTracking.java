package jmri.jmrit.logixng.actions;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.NamedBean;
import jmri.NamedBeanUsageReport;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.logixng.Base;
import jmri.jmrit.logixng.ConditionalNG;
import jmri.jmrit.logixng.DigitalActionManager;
import jmri.jmrit.logixng.FemaleSocket;
import jmri.jmrit.logixng.LogixNG_Category;
import jmri.jmrit.logixng.util.LogixNG_SelectEnum;
import jmri.jmrit.logixng.util.LogixNG_SelectNamedBean;
import jmri.jmrit.logixng.util.LogixNG_SelectString;
import jmri.jmrit.logixng.util.parser.ParserException;
import jmri.jmrit.trainrecord.TrainCorrections;
import jmri.util.ThreadingUtil;

/**
 * This action corrects what train tracking knows of a Block:
 * <ul>
 *   <li>The train named is here</li>
 *   <li>Confirm the trains recorded here</li>
 *   <li>No train is here</li>
 *   <li>The train here has been uncoupled from all its stock, or from some of
 *   it, which is left standing</li>
 *   <li>The train has been joined to the stock left standing here</li>
 *   <li>Don't trust the Block's detector</li>
 *   <li>Trust the Block's detector again</li>
 * </ul>
 * It changes only train tracking's records, nothing on the layout, and
 * nothing in Dispatcher or Warrants.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class ActionTrainTracking extends AbstractDigitalAction {

    private final LogixNG_SelectNamedBean<Block> _selectNamedBean =
            new LogixNG_SelectNamedBean<>(this, Block.class, InstanceManager.getDefault(BlockManager.class));

    private final LogixNG_SelectEnum<Operation> _selectEnum =
            new LogixNG_SelectEnum<>(this, Operation.values(), Operation.TrainIsHere);

    private final LogixNG_SelectString _selectTrainName = new LogixNG_SelectString(this);

    private final LogixNG_SelectEnum<TrainEnd> _selectEnd =
            new LogixNG_SelectEnum<>(this, TrainEnd.values(), TrainEnd.Rear);

    public ActionTrainTracking(String sys, String user) throws BadUserNameException, BadSystemNameException {
        super(sys, user);
    }

    @Override
    public Base getDeepCopy(Map<String, String> systemNames, Map<String, String> userNames) throws ParserException {
        DigitalActionManager manager = InstanceManager.getDefault(DigitalActionManager.class);
        String sysName = systemNames.get(getSystemName());
        String userName = userNames.get(getSystemName());
        if (sysName == null) {
            sysName = manager.getAutoSystemName();
        }
        ActionTrainTracking copy = new ActionTrainTracking(sysName, userName);
        copy.setComment(getComment());
        _selectNamedBean.copy(copy._selectNamedBean);
        _selectEnum.copy(copy._selectEnum);
        _selectTrainName.copy(copy._selectTrainName);
        _selectEnd.copy(copy._selectEnd);
        return manager.registerAction(copy);
    }

    public LogixNG_SelectNamedBean<Block> getSelectNamedBean() {
        return _selectNamedBean;
    }

    public LogixNG_SelectEnum<Operation> getSelectEnum() {
        return _selectEnum;
    }

    public LogixNG_SelectString getSelectTrainName() {
        return _selectTrainName;
    }

    /**
     * @return the end of the train that is left standing, or that is coupled
     *         to the stock
     * @since 5.19.4
     */
    public LogixNG_SelectEnum<TrainEnd> getSelectEnd() {
        return _selectEnd;
    }

    /** {@inheritDoc} */
    @Override
    public LogixNG_Category getCategory() {
        return LogixNG_Category.ITEM;
    }

    /** {@inheritDoc} */
    @Override
    public void execute() throws JmriException {
        ConditionalNG conditionalNG = getConditionalNG();
        Block block = _selectNamedBean.evaluateNamedBean(conditionalNG);
        if (block == null) {
            return;
        }
        Operation operation = _selectEnum.evaluateEnum(conditionalNG);
        String name = operation.isOfOneTrain() ? _selectTrainName.evaluateValue(conditionalNG) : null;
        TrainRecord.End end = operation.isAtAnEnd() ? _selectEnd.evaluateEnum(conditionalNG).getEnd() : null;
        ThreadingUtil.runOnLayoutWithJmriException(() -> {
            TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
            switch (operation) {
                case TrainIsHere:
                    TrainRecord r = name == null ? null : manager.getByName(name);
                    if (r == null) {
                        throw new JmriException(Bundle.getMessage("ActionTrainTracking_ErrorNoTrain", name));
                    }
                    TrainCorrections.trainIsHere(r, block);
                    break;
                case Confirm:
                    for (TrainRecord t : manager.getRecordsIn(block)) {
                        TrainCorrections.confirm(t);
                    }
                    break;
                case BlockIsEmpty:
                    TrainCorrections.blockIsEmpty(block);
                    break;
                case AllUncoupled:
                case SomeUncoupled:
                    uncoupled(trainFor(name, block), block, end, operation == Operation.AllUncoupled);
                    break;
                case Joined:
                    List<TrainRecord> stock = recordsIn(block, true);
                    if (stock.size() != 1) {
                        throw new JmriException(Bundle.getMessage("ActionTrainTracking_ErrorWhichStock",
                                block.getDisplayName()));
                    }
                    TrainRecord train = trainFor(name, block);
                    if (!train.isPlaced()) {
                        throw new JmriException(Bundle.getMessage("ActionTrainTracking_ErrorNotHere", train.getName(),
                                block.getDisplayName()));
                    }
                    TrainCorrections.joined(train, stock.get(0), end);
                    break;
                case DetectorNotTrusted:
                    manager.setUntrusted(block, true);
                    break;
                case DetectorTrusted:
                    manager.setUntrusted(block, false);
                    break;
                default:
                    throw new IllegalArgumentException("invalid operation: " + operation.name());
            }
        });
    }

    /**
     * @param block    a Block
     * @param standing true for stock left standing, false for trains
     * @return the records of those in it
     */
    private static List<TrainRecord> recordsIn(Block block, boolean standing) {
        List<TrainRecord> list = new ArrayList<>();
        for (TrainRecord r : InstanceManager.getDefault(TrainRecordManager.class).getRecordsIn(block)) {
            if ((r.getLeftStandingBy() != null) == standing) {
                list.add(r);
            }
        }
        return list;
    }

    /**
     * @param name  a train's name, or empty for the only train in the Block
     * @param block the Block
     * @return the train's record
     * @throws JmriException if there is no train of that name, or, with no
     *                       name given, not just one train in the Block
     */
    private static TrainRecord trainFor(String name, Block block) throws JmriException {
        if (name == null || name.trim().isEmpty()) {
            List<TrainRecord> here = recordsIn(block, false);
            if (here.size() != 1) {
                throw new JmriException(Bundle.getMessage("ActionTrainTracking_ErrorWhichTrain",
                        block.getDisplayName()));
            }
            return here.get(0);
        }
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).getByName(name);
        if (r == null || r.getLeftStandingBy() != null) {
            throw new JmriException(Bundle.getMessage("ActionTrainTracking_ErrorNoTrain", name));
        }
        return r;
    }

    private static void uncoupled(TrainRecord train, Block block, TrainRecord.End left, boolean all)
            throws JmriException {
        if (!train.getBlocks().contains(block)) {
            throw new JmriException(Bundle.getMessage("ActionTrainTracking_ErrorNotHere", train.getName(),
                    block.getDisplayName()));
        }
        try {
            // some, with how much not known: as much as it can be
            TrainCorrections.uncoupled(train, TrainCorrections.nameForStock(train), left,
                    all ? null : train.getHoldingLength());
        } catch (IllegalArgumentException ex) {
            // all else that is refused has been checked
            throw new JmriException(Bundle.getMessage("ActionTrainTracking_ErrorNotSeen", train.getName()), ex);
        }
    }

    @Override
    public FemaleSocket getChild(int index) throws IllegalArgumentException, UnsupportedOperationException {
        throw new UnsupportedOperationException("Not supported.");
    }

    @Override
    public int getChildCount() {
        return 0;
    }

    @Override
    public String getShortDescription(Locale locale) {
        return Bundle.getMessage(locale, "ActionTrainTracking_Short");
    }

    @Override
    public String getLongDescription(Locale locale) {
        String namedBean = _selectNamedBean.getDescription(locale);
        if (_selectEnum.isDirectAddressing() && _selectEnum.getEnum() == Operation.TrainIsHere) {
            return Bundle.getMessage(locale, "ActionTrainTracking_Long_Train", namedBean,
                    _selectTrainName.getDescription(locale));
        }
        if (_selectEnum.isDirectAddressing() && _selectEnum.getEnum().isAtAnEnd()) {
            return Bundle.getMessage(locale, _selectEnum.getEnum() == Operation.Joined
                    ? "ActionTrainTracking_Long_Joined" : "ActionTrainTracking_Long_Uncoupled", namedBean,
                    _selectEnum.getDescription(locale), _selectTrainName.getDescription(locale),
                    _selectEnd.getDescription(locale));
        }
        return Bundle.getMessage(locale, "ActionTrainTracking_Long", namedBean, _selectEnum.getDescription(locale));
    }

    /** {@inheritDoc} */
    @Override
    public void setup() {
        // Do nothing
    }

    /** {@inheritDoc} */
    @Override
    public void disposeMe() {
    }

    public enum Operation {
        TrainIsHere(Bundle.getMessage("ActionTrainTracking_TrainIsHere")),
        Confirm(Bundle.getMessage("ActionTrainTracking_Confirm")),
        BlockIsEmpty(Bundle.getMessage("ActionTrainTracking_BlockIsEmpty")),
        /** @since 5.19.4 */
        AllUncoupled(Bundle.getMessage("ActionTrainTracking_AllUncoupled")),
        /** @since 5.19.4 */
        SomeUncoupled(Bundle.getMessage("ActionTrainTracking_SomeUncoupled")),
        /** @since 5.19.4 */
        Joined(Bundle.getMessage("ActionTrainTracking_Joined")),
        DetectorNotTrusted(Bundle.getMessage("ActionTrainTracking_DetectorNotTrusted")),
        DetectorTrusted(Bundle.getMessage("ActionTrainTracking_DetectorTrusted"));

        private final String _text;

        private Operation(String text) {
            this._text = text;
        }

        /**
         * @return true if it is about one train, which can be named
         * @since 5.19.4
         */
        public boolean isOfOneTrain() {
            return this == TrainIsHere || isAtAnEnd();
        }

        /**
         * @return true if it is about one end of the train
         * @since 5.19.4
         */
        public boolean isAtAnEnd() {
            return this == AllUncoupled || this == SomeUncoupled || this == Joined;
        }

        @Override
        public String toString() {
            return _text;
        }
    }

    /**
     * An end of a train.
     *
     * @since 5.19.4
     */
    public enum TrainEnd {
        Rear(Bundle.getMessage("ActionTrainTracking_Rear"), TrainRecord.End.REAR),
        Front(Bundle.getMessage("ActionTrainTracking_Front"), TrainRecord.End.FRONT);

        private final String _text;
        private final TrainRecord.End _end;

        private TrainEnd(String text, TrainRecord.End end) {
            this._text = text;
            this._end = end;
        }

        public TrainRecord.End getEnd() {
            return _end;
        }

        @Override
        public String toString() {
            return _text;
        }
    }

    /** {@inheritDoc} */
    @Override
    public void getUsageDetail(int level, NamedBean bean, List<NamedBeanUsageReport> report, NamedBean cdl) {
        _selectNamedBean.getUsageDetail(level, bean, report, cdl, this, LogixNG_SelectNamedBean.Type.Action);
    }
}
