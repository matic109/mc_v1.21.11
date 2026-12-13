package dev.mccheat.attach;

public final class HookReturn<T> extends HookCallback {
    private T value;
    public HookReturn(T value) { this.value = value; }
    public T getReturnValue() { return value; }
    public void setReturnValue(T value) { this.value = value; cancel(); }
}
