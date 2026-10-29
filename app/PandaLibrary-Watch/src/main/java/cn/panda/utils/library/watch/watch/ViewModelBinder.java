package io.watch;

import androidx.lifecycle.ViewModel;

/**
 * ViewModel 绑定器接口
 */
public interface ViewModelBinder<T extends ViewModel> {
    void onBind(WatchDialog dialog, T viewModel);
}
