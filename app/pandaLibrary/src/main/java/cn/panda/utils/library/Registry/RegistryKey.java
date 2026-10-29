package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.KeyNotFoundException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class RegistryKey {

    private String name;
    private RegistryKey parent;
    private Map<String, RegistryKey> children;
    private Map<String, Object> values;

    public RegistryKey(String name, RegistryKey parent) {
        this.name = name;
        this.parent = parent;
        this.children = new LinkedHashMap<>();
        this.values = new LinkedHashMap<>();
    }

    public String getPath() {
        if (parent == null) {
            return name;
        }
        return parent.getPath() + "." + name;
    }

    public RegistryKey getChild(String name) {
        RegistryKey child = children.get(name);
        if (child == null) {
            throw new KeyNotFoundException("Key not found: " + name);
        }
        return child;
    }

    public RegistryKey createChild(String name) {
        RegistryKey child = new RegistryKey(name, this);
        children.put(name, child);
        return child;
    }

    public void setValue(String name, Object value) {
        values.put(name, value);
    }

    public Object getValue(String name) {
        Object value = values.get(name);
        if (value == null && !values.containsKey(name)) {
            throw new KeyNotFoundException("Value not found: " + name);
        }
        return value;
    }

    public List<String> listChildren() {
        return new ArrayList<>(children.keySet());
    }

    public List<String> listValues() {
        return new ArrayList<>(values.keySet());
    }

    public String getName() {
        return name;
    }

    public RegistryKey getParent() {
        return parent;
    }

    @Override
    public String toString() {
        return getPath();
    }
}
