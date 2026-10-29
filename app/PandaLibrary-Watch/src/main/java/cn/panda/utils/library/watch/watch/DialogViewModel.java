package io.watch;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Transformations;
import androidx.lifecycle.ViewModel;

import java.util.HashMap;
import java.util.Map;

/**
 * 对话框共享 ViewModel(用于跨对话框数据传递)
 */
public class DialogViewModel extends ViewModel {
    private MutableLiveData<Map<String, Object>> sharedData = new MutableLiveData<>();

    /**
     * 发布值
     */
    public void postValue(String key, Object value) {
        Map<String, Object> current = sharedData.getValue();
        if (current == null) current = new HashMap<>();
        current.put(key, value);
        sharedData.setValue(current);
    }

    /**
     * 获取值
     */
    public LiveData<Object> getValue(String key) {
        return Transformations.map(sharedData, map -> map != null ? map.get(key) : null);
    }

    /**
     * 获取所有数据
     */
    public LiveData<Map<String, Object>> getAllData() {
        return sharedData;
    }
}
