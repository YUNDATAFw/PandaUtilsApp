package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.TypeMismatchException;

public class RegistryValue {

    private long id;
    private String name;
    private Object value;
    private int typeId;

    public RegistryValue(long id, String name, Object value) {
        this.id = id;
        this.name = name;
        this.value = value;
        this.typeId = Serializer.getTypeId(value);
    }

    public RegistryValue(long id, String name, Object value, int typeId) {
        this.id = id;
        this.name = name;
        this.value = value;
        this.typeId = typeId;
    }

    public long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Object getValue() {
        return value;
    }

    public int getTypeId() {
        return typeId;
    }

    public String getTypeName() {
        return Serializer.getTypeName(typeId);
    }

    public boolean isType(int typeId) {
        return this.typeId == typeId;
    }

    public Object getTyped(int expectedType) throws TypeMismatchException {
        if (this.typeId != expectedType) {
            throw new TypeMismatchException(
                "Type mismatch for '" + name + "': expected "
                    + Serializer.getTypeName(expectedType) + " but got " + getTypeName(),
                name, "getTyped", Serializer.getTypeName(expectedType), getTypeName());
        }
        return value;
    }

    public byte[] serializeData() {
        return Serializer.serialize(value);
    }

    public void update(Object newValue) {
        this.value = newValue;
        this.typeId = Serializer.getTypeId(newValue);
    }

    @Override
    public String toString() {
        return "RegistryValue{id=" + id
            + ", name='" + name + "'"
            + ", type=" + getTypeName()
            + ", value=" + value + "}";
    }
}
