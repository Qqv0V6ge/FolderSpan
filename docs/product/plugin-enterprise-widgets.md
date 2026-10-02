# 插件企业组件与样式

组件能力参考 [Arco Design](https://arco.design/react/docs/start)，默认使用 FolderSpan 的 Compose Material3 主题。所有组件从 `@folderspan/sdk` 导入，继续使用 API v1、Widget 生命周期和稳定 key；无需 React、DOM 或 CSS 引擎。

## 组件覆盖

| 类别 | 组件与能力 |
|---|---|
| 表单 | Form、FormItem、FormController、InputNumber、Select、MultiSelect、RadioGroup、CheckboxGroup、Slider、DatePicker、TimePicker、DateRangePicker |
| 文本输入 | TextField 支持 placeholder、password、multiline、readOnly、error、prefix、suffix、supportingText |
| 按钮 | Button 的 loading、danger、small/medium/large，保留 filled/tonal/outlined/text |
| 展示与反馈 | Tag、Badge、Avatar、Descriptions、Statistic、Empty、Skeleton、Alert |
| 导航 | Tabs、Breadcrumb、Menu、Steps、Collapse |
| 数据 | Table、Pagination、Tree、TreeSelect |
| 弹层 | Dropdown、Tooltip、Popover、Modal、Drawer、Popconfirm |

布局组件和原有基础组件继续可用。TextField.multiline 默认 true，保留原有多行行为；单行输入设为 false。图表、富文本、任意 CSS 文本、DOM 选择器不在当前接口范围。

## CSS 风格的 sx

```ts
Column({
    sx: {
        width: '100%', padding: 12, gap: 8,
        backgroundColor: 'surface', borderColor: 'outline', borderWidth: 1, borderRadius: 16,
        md: { padding: 24, gap: 16 },
    },
    children: [Text('统计', { sx: { fontSize: 24, fontWeight: 700, color: '#1677ff' } })],
});
```

`WidgetStyle` 使用类型化对象：尺寸数值为 dp，fontSize/lineHeight/letterSpacing 为 sp。width/height/min/max 支持数值、`auto` 和 `0%`–`100%`；百分比相对父容器的有限约束，滚动主轴无界时不能使用百分比高度。width/height 是目标尺寸，会限制在 min/max 区间内，例如 `width: '100%', maxWidth: 960` 在宽窗口中收窄至 960dp。min 大于 max 或无界百分比显示节点诊断，不会让宿主崩溃。未使用 sx 的旧页面根节点继续填满可用区域；使用 sx 的根节点可按自然尺寸或显式百分比布局。

支持 margin/padding 及 Top/Right/Bottom/Left、gap/rowGap/columnGap、justifyContent、alignItems、Row 的 flexWrap、backgroundColor/color/borderColor、borderWidth/borderRadius、boxShadow（dp elevation）、opacity、fontSize/fontWeight/lineHeight/letterSpacing、textAlign/textOverflow/maxLines。没有浏览器级联、选择器、calc、远程字体或任意样式执行。

颜色可以用宿主语义 token：onSurface/onSurfaceVariant/primary/secondary/tertiary/error/surface/surfaceVariant/outline/transparent，也可用 `#RGB/#RGBA/#RRGGBB/#RRGGBBAA`。未指定时跟随宿主深浅主题。

背景使用 `sx.backgroundColor`，例如 `Container({ sx: { backgroundColor: '#dbeafe', color: '#1e3a8a', padding: 16 }, child: Text('自定义背景') })`。Stack 子项保留各自尺寸，文字背景只覆盖文字区域；需要覆盖整层时显式设置子项的宽高。

优先级：组件默认 → 原有 Layout 属性 → sx 普通属性 → base → 当前响应式覆盖 → hover/focus/pressed；禁用时只使用 disabled 状态覆盖。sm/md/lg 从页面可用宽度 600/840/1200 dp 起生效，依次合并。override 只接受平铺 StyleProperties，不可继续嵌套 override。状态样式在组件自身交互支持的状态上生效。旧 Button.style 仍表示按钮种类，不承载样式对象。sx 中的有限 height/maxHeight 可以约束 Expanded；响应式样式当前未提供有限主轴时，渲染器显示布局诊断。

## 表单管理

在页面实例上创建 FormController，通过 onUpdate 调用 setState。`bind<T>(name)` 返回 value、onChange、error、supportingText，可展开到输入组件。rules 支持 required、minLength/maxLength、min/max、message 和同步/异步 validate。

```ts
const form = new FormController({ name: '' }, {
    name: [{ required: true, message: '请输入名称' }],
}, () => page.setState(() => { page.state.fields = { ...form.values }; }));
TextField({ label: '名称', ...form.bind<string>('name') });
Button({ text: '提交', loading: form.submitting, onPressed: async () => {
    await form.submit(async values => { /* 保存 values */ });
} });
```

validate 校验全部配置字段；submit 阻止重复提交，仅校验成功时调用保存函数。setValue 使过期异步校验失效，reset 恢复初始值并清空 errors/touched/dirty；异常继续进入 SDK 事件诊断，submitting 在 finally 中恢复。

FormController 本身不是 JSON state。需要跨重载保留表单值时，像示例一样将 values 同步到页面 state，并在 initState 用恢复后的值创建 controller。提交中和校验中的 Promise 不跨重载恢复。

Slider 在拖动时立即更新位置与当前数值，并发送 `onChange`；宿主返回的旧帧不会覆盖较新的拖动值，最新事件确认仍可接受插件修正。页面移除释放本地值，热重启重置，热重载保留。

DatePicker 使用年份 1–9999 的本地日历 `YYYY-MM-DD`，TimePicker 使用 24 小时 `HH:mm`；DateRangePicker 使用 `{start, end}`，允许空范围和仅起始日期；终止日期需要同时填写起始日期，非空范围必须 start ≤ end。不会把业务日期转换成用户时区时间戳。

日期与范围选择器使用紧凑日期标题，七列日历和年份列表在插件页面内绘制，日期运算使用 kotlinx.datetime；日期输入仍使用 Material3 的格式和校验。小于 304dp 的页面使用输入模式，范围的开始和结束日期纵向排列。时间使用 24 小时输入控件，无效时间不能确认。选择器只在插件页面中显示，确认和取消操作始终保留在可见区域，取消不发送值更新。

## 表格与树

Table 的 rows 是当前页数据，rowKey 指向稳定的字符串或数值 ID。columns 支持 key/title/width、fixed: left/right、sortable、filters 和 render(row,index)。自定义单元格是真实 Widget 子树，按钮和 StatefulWidget 仍可接收事件、保存状态。最多 100 列，列宽至少 48 dp，整树继续受 2000 节点、32 层、512 KiB 限制。

TableState 包含 page/pageSize/selectedKeys/filters，可选 sort: `{key,direction:'asc'|'desc'}`。onChange 返回新状态；插件负责查询、排序、筛选、切页和 total 更新。表格不隐式修改数据，也不会自动调用网络。选择全部仅作用于当前页，保留其他页的已选 key。固定表头位于惰性行列表外，左右固定列保留在中间滚动区域外；窄屏放不下固定列时整体水平滚动，确保各列可访问。分页变化返回 `{page,pageSize}`。

Tree 使用 key/label/children/hasChildren。TreeState 包含 selectedKeys/expandedKeys/checkedKeys，onChange 返回更新后的状态。hasChildren 且尚无 children 的节点展开时调用 onLoadChildren(key)，插件异步加载后更新 nodes；默认选中单个节点，勾选按独立节点处理，不自动级联到子节点。TreeSelect 以缩进层级展示可选择节点。

Tabs/Collapse 的 items 使用 value/label/child，其他导航组件使用 value/label。Tabs.value 为单个字符串，Collapse.value 为展开值数组；状态由插件更新。选项 disabled 时不可操作。

## 弹层、示例与验证

Modal/Drawer/Popover/Popconfirm 使用受控 open 和 onClose；插件在回调中修改 open。Modal/Drawer 的 dismissOnBackdrop 默认 true。Esc、页面内遮罩和关闭按钮触发关闭事件；返回先关闭最上层，再退出页面。所有插件选择器、菜单、提示及弹层都在插件页面内部绘制，按页面边界裁剪和定位，不创建应用级 Dialog/Popup，不覆盖宿主顶部栏或侧栏。Tooltip 不阻塞页面操作；其他弹层的遮罩只拦截插件页面内的点击，并阻止键盘焦点进入页面底层控件。关闭嵌套弹层后恢复上一层焦点，宿主导航始终可操作。弹层内容、表格单元格均通过普通 children 传输，关闭页面和移除组件会释放内容。

`plugin/examples/enterprise-gallery` 展示全部新增组件、响应式样式、完整表单及插件负责的表格查询。运行 `node plugin/tooling/test/fixtures.mjs` 生成 `plugin/build/examples/enterprise-gallery.fsplugin`；本地 SDK 需先 `npm run build --prefix plugin/sdk`。构建该示例也纳入 Gradle 的 fixture 生成任务。

维护验证：`npm test --prefix plugin/sdk`、`npm test --prefix plugin/tooling`、`./gradlew --no-daemon :plugin:jvmTest :app:shared:jvmTest`。Android/JS/Wasm 共用渲染代码，iOS 编译和交互仍须在 macOS/Xcode 环境验证。
