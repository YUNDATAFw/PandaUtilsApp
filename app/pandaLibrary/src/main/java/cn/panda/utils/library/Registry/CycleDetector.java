package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.CircularReferenceException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Stack;

public class CycleDetector {

    private final RelationManager relationManager;

    public CycleDetector(RelationManager relationManager) {
        this.relationManager = relationManager;
    }

    public boolean checkAddRef(String source, String target) throws CircularReferenceException {
        if (source.equals(target)) {
            throw new CircularReferenceException(
                "Self-referencing: '" + source + "' cannot ref itself",
                source, "checkAddRef", source, target);
        }
        dfsCheck(target, source);
        return true;
    }

    public boolean checkAddOneway(String source, String target) throws CircularReferenceException {
        if (source.equals(target)) {
            throw new CircularReferenceException(
                "Self-referencing: '" + source + "' cannot oneway to itself",
                source, "checkAddOneway", source, target);
        }
        dfsCheck(target, source);
        return true;
    }

    public boolean checkAddMutual(String a, String b) throws CircularReferenceException {
        if (a.equals(b)) {
            throw new CircularReferenceException(
                "Self-referencing: '" + a + "' cannot be mutual with itself",
                a, "checkAddMutual", a, b);
        }
        dfsCheck(b, a);
        dfsCheck(a, b);
        return true;
    }

    private void dfsCheck(String startNode, String target) throws CircularReferenceException {
        Set<String> visited = new HashSet<>();
        Stack<String> stack = new Stack<>();
        stack.push(startNode);
        while (!stack.isEmpty()) {
            String node = stack.pop();
            if (node.equals(target)) {
                throw new CircularReferenceException(
                    "Circular reference detected: adding relation would create a cycle "
                        + "involving '" + target + "'",
                    target, "dfsCheck", startNode, target,
                    startNode + " -> ... -> " + target + " -> " + startNode);
            }
            if (!visited.contains(node)) {
                visited.add(node);
                stack.addAll(getAllTargets(node));
            }
        }
    }

    private List<String> getAllTargets(String node) {
        List<String> targets = new ArrayList<>();

        String refTarget = relationManager.getRefTarget(node);
        if (refTarget != null) {
            targets.add(refTarget);
        }

        Map<String, String> onewayIndex = relationManager.getOnewayIndex();
        String onewayTarget = onewayIndex.get(node);
        if (onewayTarget != null) {
            targets.add(onewayTarget);
        }

        Set<String> mutualPartners = relationManager.getMutualPartners(node);
        targets.addAll(mutualPartners);

        return targets;
    }

    private List<String> getAllSources(String node) {
        List<String> sources = new ArrayList<>();

        sources.addAll(relationManager.getIncomingOneway(node));

        Map<String, String> refIndex = relationManager.getRefIndex();
        for (Map.Entry<String, String> entry : refIndex.entrySet()) {
            if (entry.getValue().equals(node)) {
                sources.add(entry.getKey());
            }
        }

        sources.addAll(relationManager.getMutualPartners(node));

        return sources;
    }
}
