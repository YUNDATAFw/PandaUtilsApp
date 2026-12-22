# ============================================================================
# pandaLibrary consumer ProGuard / R8 规则
# ----------------------------------------------------------------------------
# 本文件只放「必须由使用方一起合并」的规则。
# HttpUtils 绝大多数 API 都是普通 Kotlin 调用，不需要 keep；
# 唯一依赖反射的是 HttpUtils.json.JsonCodec（json(POJO) / decode(...)）。
#
# 推荐做法（二选一）：
#
# 1）优先使用显式序列化，完全避开反射：
#      client.post(url).json("{\"name\":\"panda\"}")
#      client.post(url).json(mapOf("name" to "panda"))
#      JsonCodec.DEFAULT.encode(...) 只传 Map / List / 基本类型
#    这样无需任何 keep 规则。
#
# 2）必须用 POJO 时，为自己的模型包保留「字段名 + 无参构造」。
#    JsonCodec 通过 Field.getName() 决定 JSON key，通过
#    Class.getDeclaredConstructor() 创建实例；R8 重命名/裁剪后会解析失败。
#    把下面两条取消注释，并改成你的模型包名（示例：com.example.app.model）：
#
# -keepclassmembers class com.example.app.model.** {
#     <fields>;
# }
# -keepclassmembers class com.example.app.model.** {
#     <init>();
# }
#
# 说明：
# - 用 <fields> 而不是 *，避免保留方法签名带来的体积膨胀；
# - 只保留「会被 JsonCodec 读写」的包，不要用 ** 全量保留；
# - 如果字段名与 JSON key 不一致，请在 POJO 里改用显式的 DTO 转换。
#
# 其它模块（Registry 等）不依赖反射访问使用方类，无需额外规则。
#
# BluetoothUtils：
# - 协议帧、Header、GATT 队列、Nordic Android-BLE-Library 2.11.0 均不使用反射，
#   无需额外 keep 规则；
# - 唯一可能触发反射的路径是调用 BtCodec.json(MyModel.class) 时复用了
#   HttpUtils.json.JsonCodec，此时同样按上面第 2 条为模型包保留字段名与无参构造；
#   推荐使用 BtBody.json(String) / BtBody.msgpack(Map) 或 BtCodec.msgpackMap() 避开反射。
# ============================================================================
