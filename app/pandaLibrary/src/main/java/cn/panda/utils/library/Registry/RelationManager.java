package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.RelationConflictException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class RelationManager {

    public static final String REL_REF = "ref";
    public static final String REL_ONEWAY = "oneway";
    public static final String REL_MUTUAL = "mutual";

    public static class Relation {
        private final String source;
        private final String target;
        private final String relType;

        public Relation(String source, String target, String relType) {
            this.source = source;
            this.target = target;
            this.relType = relType;
        }

        public String getSource() {
            return source;
        }

        public String getTarget() {
            return target;
        }

        public String getRelType() {
            return relType;
        }

        @Override
        public String toString() {
            if (REL_MUTUAL.equals(relType)) {
                return source + " <-> " + target + " (" + relType + ")";
            }
            return source + " -> " + target + " (" + relType + ")";
        }
    }

    private final Map<String, String> refIndex = new HashMap<>();
    private final Map<String, String> onewayIndex = new HashMap<>();
    private final Map<String, Set<String>> mutualIndex = new HashMap<>();

    public void addRef(String source, String target) throws RelationConflictException {
        validateNoConflict(source, REL_REF);
        refIndex.put(source, target);
    }

    public void addOneway(String source, String target) throws RelationConflictException {
        validateNoConflict(source, REL_ONEWAY);
        onewayIndex.put(source, target);
    }

    public void addMutual(String a, String b) throws RelationConflictException {
        validateNoConflict(a, REL_MUTUAL);
        validateNoConflict(b, REL_MUTUAL);
        mutualIndex.computeIfAbsent(a, k -> new HashSet<>()).add(b);
        mutualIndex.computeIfAbsent(b, k -> new HashSet<>()).add(a);
    }

    public void removeRef(String source) {
        refIndex.remove(source);
    }

    /**
     * 解除指定 source 到 target 的 ref（精确匹配）
     */
    public boolean removeRef(String source, String target) {
        String current = refIndex.get(source);
        if (target.equals(current)) {
            refIndex.remove(source);
            return true;
        }
        return false;
    }

    public void removeOneway(String source) {
        onewayIndex.remove(source);
    }

    /**
     * 解除指定 source 到 target 的 oneway（精确匹配）
     */
    public boolean removeOneway(String source, String target) {
        String current = onewayIndex.get(source);
        if (target.equals(current)) {
            onewayIndex.remove(source);
            return true;
        }
        return false;
    }

    public void removeMutual(String a, String b) {
        Set<String> partnersA = mutualIndex.get(a);
        if (partnersA != null) {
            partnersA.remove(b);
            if (partnersA.isEmpty()) {
                mutualIndex.remove(a);
            }
        }
        Set<String> partnersB = mutualIndex.get(b);
        if (partnersB != null) {
            partnersB.remove(a);
            if (partnersB.isEmpty()) {
                mutualIndex.remove(b);
            }
        }
    }

    public void removeAllFor(String key) {
        refIndex.remove(key);
        for (Map.Entry<String, String> entry : new ArrayList<>(refIndex.entrySet())) {
            if (entry.getValue().equals(key)) {
                refIndex.remove(entry.getKey());
            }
        }

        onewayIndex.remove(key);
        for (Map.Entry<String, String> entry : new ArrayList<>(onewayIndex.entrySet())) {
            if (entry.getValue().equals(key)) {
                onewayIndex.remove(entry.getKey());
            }
        }

        Set<String> partners = mutualIndex.remove(key);
        if (partners != null) {
            for (String partner : partners) {
                Set<String> partnerSet = mutualIndex.get(partner);
                if (partnerSet != null) {
                    partnerSet.remove(key);
                    if (partnerSet.isEmpty()) {
                        mutualIndex.remove(partner);
                    }
                }
            }
        }
    }

    public String getRefTarget(String source) {
        return refIndex.get(source);
    }

    public String getOnewaySource(String key) {
        for (Map.Entry<String, String> entry : onewayIndex.entrySet()) {
            if (entry.getValue().equals(key)) {
                return entry.getKey();
            }
        }
        return null;
    }

    public Set<String> getMutualPartners(String key) {
        Set<String> partners = mutualIndex.get(key);
        return partners != null ? new HashSet<>(partners) : new HashSet<>();
    }

    public boolean isRef(String key) {
        return refIndex.containsKey(key);
    }

    public boolean isOneway(String key) {
        return onewayIndex.containsKey(key);
    }

    public boolean isMutual(String key) {
        return mutualIndex.containsKey(key);
    }

    /**
     * P3-5: 用给定关系列表整体替换当前关系表（导入回滚用）。
     * <p>调用方传入的通常是 {@link #getAllRelations()} 的快照，因此不存在冲突。
     */
    public void replaceAll(List<Relation> relations) {
        refIndex.clear();
        onewayIndex.clear();
        mutualIndex.clear();
        if (relations == null) {
            return;
        }
        for (Relation relation : relations) {
            try {
                if (REL_MUTUAL.equals(relation.getRelType())) {
                    addMutual(relation.getSource(), relation.getTarget());
                } else if (REL_ONEWAY.equals(relation.getRelType())) {
                    addOneway(relation.getSource(), relation.getTarget());
                } else {
                    addRef(relation.getSource(), relation.getTarget());
                }
            } catch (RelationConflictException e) {
                // 快照自洽，正常不会发生；忽略单条以保持其余关系可用
            }
        }
    }

    public List<Relation> getAllRelations() {
        List<Relation> relations = new ArrayList<>();
        for (Map.Entry<String, String> entry : refIndex.entrySet()) {
            relations.add(new Relation(entry.getKey(), entry.getValue(), REL_REF));
        }
        for (Map.Entry<String, String> entry : onewayIndex.entrySet()) {
            relations.add(new Relation(entry.getKey(), entry.getValue(), REL_ONEWAY));
        }
        for (Map.Entry<String, Set<String>> entry : mutualIndex.entrySet()) {
            for (String partner : entry.getValue()) {
                if (entry.getKey().compareTo(partner) < 0) {
                    relations.add(new Relation(entry.getKey(), partner, REL_MUTUAL));
                }
            }
        }
        return relations;
    }

    public List<String> getIncomingOneway(String key) {
        List<String> sources = new ArrayList<>();
        for (Map.Entry<String, String> entry : onewayIndex.entrySet()) {
            if (entry.getValue().equals(key)) {
                sources.add(entry.getKey());
            }
        }
        return sources;
    }

    public Map<String, String> getRefIndex() {
        return new HashMap<>(refIndex);
    }

    public Map<String, String> getOnewayIndex() {
        return new HashMap<>(onewayIndex);
    }

    public Map<String, Set<String>> getMutualIndex() {
        Map<String, Set<String>> copy = new HashMap<>();
        for (Map.Entry<String, Set<String>> entry : mutualIndex.entrySet()) {
            copy.put(entry.getKey(), new HashSet<>(entry.getValue()));
        }
        return copy;
    }

    private void validateNoConflict(String key, String newRel) throws RelationConflictException {
        if (refIndex.containsKey(key)) {
            String existing = refIndex.get(key);
            if (!REL_REF.equals(newRel)) {
                throw new RelationConflictException(
                    "Key '" + key + "' already has ref relation to '" + existing
                        + "', cannot add " + newRel + " relation",
                    key, "validateNoConflict", REL_REF, existing, newRel);
            }
        }
        if (onewayIndex.containsKey(key)) {
            String existing = onewayIndex.get(key);
            if (!REL_ONEWAY.equals(newRel)) {
                throw new RelationConflictException(
                    "Key '" + key + "' already has oneway relation to '" + existing
                        + "', cannot add " + newRel + " relation",
                    key, "validateNoConflict", REL_ONEWAY, existing, newRel);
            }
        }
        if (mutualIndex.containsKey(key)) {
            if (!REL_MUTUAL.equals(newRel)) {
                throw new RelationConflictException(
                    "Key '" + key + "' already has mutual relation, cannot add "
                        + newRel + " relation",
                    key, "validateNoConflict", REL_MUTUAL, newRel);
            }
        }
    }
}
