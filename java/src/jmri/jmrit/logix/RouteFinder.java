package jmri.jmrit.logix;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds the routes from one block to another, up to a number of blocks long.
 * <p>
 * A layout with loops has very many ways to run on for that many blocks, and
 * few of them arrive. So the fewest blocks from each point to the destination
 * are found first, and only ways that can still arrive in the blocks left are
 * followed. This changes none of the routes found, nor their order. Where none
 * arrives, every way is followed, for the search tree that can then be shown.
 */
public class RouteFinder implements Runnable {

    private WarrantRoute _caller;
    private BlockOrder _originBlockOrder;
    private BlockOrder _destBlockOrder;
    private BlockOrder _viaBlockOrder;
    private BlockOrder _avoidBlockOrder;
    private ArrayList<DefaultMutableTreeNode> _destNodes;
    private DefaultTreeModel _tree;

    private OBlock _destBlock;
    private String _dPathName;
    private String _dEntryName;
    private OBlock _viaBlock;
    private String _vPathName;
    private OBlock _avoidBlock;
    private String _aPathName;

    private int _maxBlocks;
    /** For each exit a route can leave by, the fewest more blocks to the destination; null to follow every way. */
    private Map<List<Object>, Integer> _blocksToGo;
    private volatile boolean _quit = false;
    private volatile boolean _cancelled = false;

    protected RouteFinder(WarrantRoute f, BlockOrder origin, BlockOrder dest,
            BlockOrder via, BlockOrder avoid, int maxB) {
        _caller = f;
        _originBlockOrder = origin;
        _destBlockOrder = dest;
        _viaBlockOrder = via;
        _avoidBlockOrder = avoid;
        _maxBlocks = maxB;
    }

    protected synchronized void quit() {
        log.debug("quit= {}", _quit);
        _quit = true;
    }

    /**
     * Stop the search without reporting any result, e.g. because a new
     * search has replaced it.
     */
    protected synchronized void cancel() {
        log.debug("cancel");
        _cancelled = true;
        _quit = true;
    }

    static class RouteNode extends DefaultMutableTreeNode {

        boolean _needsViaAncestor = false;

        RouteNode(Object userObject) {
            super(userObject);
        }

        RouteNode(Object userObject, boolean needsViaAncestor) {
            super(userObject);
            _needsViaAncestor = needsViaAncestor;
        }

        void hasViaAncestor(boolean hasViaAncestor) {
            _needsViaAncestor = !hasViaAncestor;
        }

        boolean needsViaAncestor() {
            return _needsViaAncestor;
        }

    }

    @Override
    public void run() {
        _destBlock = _destBlockOrder.getBlock();
        _dPathName = _destBlockOrder.getPathName();
        _dEntryName = _destBlockOrder.getEntryName();
        _viaBlock = null;
        _vPathName = null;
        if (_viaBlockOrder != null) {
            _vPathName = _viaBlockOrder.getPathName();
            _viaBlock = _viaBlockOrder.getBlock();
        }
        _avoidBlock = null;
        _aPathName = null;
        if (_avoidBlockOrder != null) {
            _aPathName = _avoidBlockOrder.getPathName();
            _avoidBlock = _avoidBlockOrder.getBlock();
        }

        _destNodes = new ArrayList<>();
        int level = 0;
        if (log.isDebugEnabled()) {
            log.debug("Origin= \"{}\" Path= \"{}\" Exit= \"{}\"",  _originBlockOrder.getBlock().getDisplayName(),
                    _originBlockOrder.getPathName(), _originBlockOrder.getExitName());
            log.debug("Destination= \"{}\" Path= \"{}\" Entry= \"{}\"",  _destBlock.getDisplayName(), _dPathName, _dEntryName);
        }
        RouteNode root = new RouteNode(_originBlockOrder, (_viaBlockOrder != null));
        _tree = new DefaultTreeModel(root);
        ArrayList<RouteNode> nodes = new ArrayList<>();
        nodes.add(root);
        Map<List<Object>, Integer> blocksToGo = findBlocksToGo(root);
        Integer fewest = blocksToGo.get(exitOf(root));
        _blocksToGo = fewest != null && fewest <= _maxBlocks ? blocksToGo : null;
        while (level < _maxBlocks && !_quit) {
            nodes = makeLevel(nodes, level);
            log.debug("level {} has {} nodes. quit= {}", level, nodes.size(), _quit);
            level++;
        }
        if (_cancelled) {
            log.debug("search cancelled at level {}", level);
            return;
        }
        jmri.util.ThreadingUtil.runOnLayout(() -> {
            if (_cancelled) {    // cancelled while waiting to report
                return;
            }
            if (_destNodes.isEmpty()) {
                _caller.debugRoute(_tree, _originBlockOrder, _destBlockOrder);
            } else {
                _caller.pickRoute(_destNodes, _tree);
            }
        });
    }

    /**
     * What decides where a route can go on to: the portal it leaves a block
     * by, and whether it has yet to pass the Via block.
     */
    private static List<Object> exitOf(RouteNode node) {
        BlockOrder order = (BlockOrder) node.getUserObject();
        return Arrays.asList(order.getBlock(), order.getExitName(), node.needsViaAncestor());
    }

    /**
     * Find the fewest more blocks from each exit that can be reached from the
     * origin to the destination. Each exit is looked at once, however many
     * ways lead to it.
     *
     * @param root the origin
     * @return the number of blocks by exit (see {@link #exitOf}); an exit the
     *         destination can't be reached from is left out
     */
    private Map<List<Object>, Integer> findBlocksToGo(RouteNode root) {
        Map<List<Object>, List<List<Object>>> cameFrom = new HashMap<>();
        Map<List<Object>, Integer> blocksToGo = new HashMap<>();
        ArrayDeque<List<Object>> arriving = new ArrayDeque<>();
        ArrayDeque<RouteNode> toDo = new ArrayDeque<>();
        cameFrom.put(exitOf(root), new ArrayList<>());
        toDo.add(root);
        while (!toDo.isEmpty() && !_quit) {
            RouteNode node = toDo.remove();
            List<Object> exit = exitOf(node);
            for (RouteNode child : nextNodes(node, true)) {
                List<Object> childExit = exitOf(child);
                if (!cameFrom.containsKey(childExit)) {
                    cameFrom.put(childExit, new ArrayList<>());
                    toDo.add(child);
                }
                cameFrom.get(childExit).add(exit);
                if (isDestination(node, child) && blocksToGo.putIfAbsent(exit, 1) == null) {
                    arriving.add(exit);
                }
            }
        }
        // work back from the exits that lead straight into the destination
        while (!arriving.isEmpty()) {
            List<Object> exit = arriving.remove();
            for (List<Object> before : cameFrom.get(exit)) {
                if (blocksToGo.putIfAbsent(before, blocksToGo.get(exit) + 1) == null) {
                    arriving.add(before);
                }
            }
        }
        return blocksToGo;
    }

    /** Whether a route through the parent arrives at the destination with the child. */
    private boolean isDestination(RouteNode parent, RouteNode child) {
        BlockOrder order = (BlockOrder) child.getUserObject();
        return !parent.needsViaAncestor() && _destBlock == order.getBlock()
                && _dPathName.equals(order.getPathName()) && _dEntryName.equals(order.getEntryName());
    }

    /**
     * The ways on from a node: each path from the portal it leaves by, except
     * the one to avoid.
     *
     * @param node      the node
     * @param logFaults true to log a portal that leads nowhere
     * @return a node for each way, not yet in the tree
     */
    @SuppressFBWarnings(value="BC_UNCONFIRMED_CAST_OF_RETURN_VALUE", justification="OBlock extends Block")
    private List<RouteNode> nextNodes(RouteNode node, boolean logFaults) {
        List<RouteNode> children = new ArrayList<>();
        BlockOrder pOrder = (BlockOrder) node.getUserObject();
        OBlock pBlock = pOrder.getBlock();
        String pName = pOrder.getExitName();    // is entryName of next block
        Portal exitPortal = pBlock.getPortalByName(pName);
        if (exitPortal == null) {
            log.trace("Dead branch: block= \"{}\" has no exit portal", pBlock.getDisplayName());
            return children;
        }
        OBlock nextBlock = exitPortal.getOpposingBlock(pBlock);
        List<OPath> paths = exitPortal.getPathsFromOpposingBlock(pBlock);
        if (paths.isEmpty() && logFaults) {
            if (nextBlock == null) {
                log.error("Portal \"{}\" is malformed! \"{}\" not connected to another block!",
                        pName, pBlock.getDisplayName());
            } else {
                log.error("Portal \"{}\" does not have any paths from \"{}\" to \"{}\"",
                        pName, pBlock.getDisplayName(), nextBlock.getDisplayName());
            }
        }
        for (OPath path : paths) {
            if (_avoidBlock != null && _avoidBlock.equals(nextBlock) && _aPathName.equals(path.getName())) {
                continue;
            }
            BlockOrder nOrder = new BlockOrder((OBlock) path.getBlock(), path.getName(), pName,
                    path.getOppositePortalName(pName));
            RouteNode child = new RouteNode(nOrder, node.needsViaAncestor());
            if (_viaBlock != null && _viaBlock.equals(nextBlock) && _vPathName.equals(path.getName())) {
                child.hasViaAncestor(true);
            }
            children.add(child);
        }
        return children;
    }

    /**
     * Examines list of nodes at a given level for the destination node and
     * makes a list of nodes of the next level.
     * @param nodes list of route nodes
     * @param level level of the nodes
     * @return list of  route nodes at level
     */
    ArrayList<RouteNode> makeLevel(ArrayList<RouteNode> nodes, int level) {
        ArrayList<RouteNode> children = new ArrayList<>();
        int blocksLeft = _maxBlocks - level - 1;    // after the children made here
        for (RouteNode node : nodes) {
            for (RouteNode child : nextNodes(node, false)) {
                boolean arrives = isDestination(node, child);
                if (!arrives && _blocksToGo != null
                        && _blocksToGo.getOrDefault(exitOf(child), Integer.MAX_VALUE) > blocksLeft) {
                    continue;   // can't arrive in the blocks left
                }
                _tree.insertNodeInto(child, node, node.getChildCount());
                if (arrives) {
                    _destNodes.add(child);
                }
                children.add(child);
                if (_quit) {
                    return children;
                }
            }
        }
        return children;
    }

    private static final Logger log = LoggerFactory.getLogger(RouteFinder.class);
}
