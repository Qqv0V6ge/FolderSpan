# Any 泛型返回的冻结边界

全量 Compose Any 返回草稿未作为可用 SDK 合同交付。正常 SDK 与宿主在原生调用前分别拒绝 `Any` / `Any?` 静态泛型 getter 和 `R=Any` Builder；`Array`、`Function1` 泛型返回也保持未开放。固定 `void` 回调、基础 Any 值及成员、既有有限返回不受此冻结影响。

[冻结清单](../../../../plugin/graphics-bindings/frozen/full-compose-any/manifest.json) 保存原路径、冻结路径与摘要。`plugin/graphics-bindings/frozen/full-compose-any/` 中的源码、生成器和观察夹具属于未验草稿，不进入正常 Kotlin sourceSet、自动 fixture 或 SDK 测试入口；保留这些字节不表示 API 已获支持。

正常回归继续覆盖前置拒绝、类型与拥有者校验、资源计费和释放；不能因冻结移除已有 primitive、unsigned、资源或文字所有权保护。字体来源校验、provider 退休、消费者保活与失败债务沿用稳定实现。

当前交付范围和未验证平台分别见 [设计](design.md) 与 [任务清单](tasks.md)。冻结草稿及历史字体工件不能代替当前源码的验收结果。
