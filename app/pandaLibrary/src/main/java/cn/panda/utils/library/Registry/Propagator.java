package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.MaxDepthExceededException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class Propagator {

    public static final int MAX_PROPAGATION_DEPTH = 10;

    public interface SetCallback {
        void set(String key, Object value);
    }

    private final RelationManager relationManager;
    private final SetCallback setCallback;

    public Propagator(RelationManager rm, SetCallback callback) {
        this.relationManager = rm;
        this.setCallback = callback;
    }

    public List<String> propagate(String sourceKey, Object newValue) {
        Set<String> visited = new LinkedHashSet<>();
        visited.add(sourceKey);
        List<String> propagated = new ArrayList<>();

        Map<String, String> onewayIndex = relationManager.getOnewayIndex();
        for (Map.Entry<String, String> entry : onewayIndex.entrySet()) {
            if (entry.getKey().equals(sourceKey) && !visited.contains(entry.getValue())) {
                doPropagate(entry.getValue(), newValue, visited, 0);
            }
        }

        Set<String> mutualPartners = relationManager.getMutualPartners(sourceKey);
        for (String partner : mutualPartners) {
            if (!visited.contains(partner)) {
                doPropagate(partner, newValue, visited, 0);
            }
        }

        visited.remove(sourceKey);
        propagated.addAll(visited);
        return propagated;
    }

    private void doPropagate(String target, Object value, Set<String> visited, int depth) {
        if (depth >= MAX_PROPAGATION_DEPTH) {
            throw new MaxDepthExceededException(
                "Maximum propagation depth (" + MAX_PROPAGATION_DEPTH + ") exceeded"
                    + " while propagating from '" + target + "' (actual depth: " + (depth + 1) + ")",
                target, String.valueOf(MAX_PROPAGATION_DEPTH), String.valueOf(depth + 1), "propagate");
        }
        if (visited.contains(target)) {
            return;
        }
        visited.add(target);
        setCallback.set(target, value);

        Map<String, String> onewayIndex = relationManager.getOnewayIndex();
        for (Map.Entry<String, String> entry : onewayIndex.entrySet()) {
            if (entry.getKey().equals(target) && !visited.contains(entry.getValue())) {
                doPropagate(entry.getValue(), value, visited, depth + 1);
            }
        }

        Set<String> mutualPartners = relationManager.getMutualPartners(target);
        for (String partner : mutualPartners) {
            if (!visited.contains(partner)) {
                doPropagate(partner, value, visited, depth + 1);
            }
        }
    }
}
