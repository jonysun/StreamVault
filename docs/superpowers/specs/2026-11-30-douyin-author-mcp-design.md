# 抖音作者收藏下载 MCP 接口

接口契约已确认

## 工具

`submit_douyin_author` 接收一个抖音作者主页，在现有 `/mcp` 端点使用同一个 MCP 令牌。一次调用创建或定位一个作者「作品」收藏任务。新建任务后立即尝试将首轮抓取放入持久队列。默认启用持续监控。

使用独立工具名可以让客户端用不同的参数和描述区分作者收藏与单作品下载。作者收藏复用现有的收藏任务去重、持久队列、作品下载和监控调度。

## 入参

| 字段 | 类型 | 必填 | 约束与默认值 |
| --- | --- | --- | --- |
| `profileUrl` | string | 是 | 最多 2048 字符。接收 `https://www.douyin.com/user/<secUid>` 或 `https://douyin.com/user/<secUid>`。校验 HTTPS、主机和路径后直接提取 `secUid`，保留大小写。普通分享追踪参数会被忽略，出现 `modal_id` 时返回无效主页错误。 |
| `taskName` | string | 否 | 去除首尾空白后 1–100 字符。省略时优先取已保存的作者昵称，其次查现有抖音作者资料接口。昵称会清理路径字符并限制长度，后缀为 `的作品`。无法取得可用昵称时使用 `抖音作者的作品`。 |
| `initialFetchLimit` | integer | 否 | 默认 `20`，范围 `1–100`。映射到收藏任务的首次抓取上限 `omaxcur`。这是首轮抓取限制。后续监控按站点现有增量策略运行。 |
| `monitor` | boolean | 否 | 默认 `true`，按后台全局收藏调度持续抓取。传 `false` 时只执行首轮。 |

```json
{
  "profileUrl": "https://www.douyin.com/user/MS4wLjABAAAA-example",
  "taskName": "示例作者的作品",
  "initialFetchLimit": 20
}
```

MCP 输入 Schema 允许表中的四个字段。未知参数和显式 `null` 返回 `INVALID_ARGUMENT`。

## 返回字段

| 字段 | 类型 | 含义 |
| --- | --- | --- |
| `taskId` | integer | 收藏任务 ID，可在后台定位任务。 |
| `platformKey` | string | 固定为 `douyin`。 |
| `authorUid` | string | 规范化后的 `secUid`。 |
| `taskName` | string | 已保存的任务名称。 |
| `initialFetchLimit` | integer 或 null | 已保存的首次抓取覆盖值。旧任务使用站点默认值时返回 `null`。 |
| `monitor` | boolean | 已保存的监控设置。 |
| `monitorStatus` | string 或 null | 新建任务为 `OFF`、`SCHEDULED` 或 `SCHEDULE_FAILED`。重复提交时为 `null`，本次未尝试注册调度。 |
| `status` | string | `QUEUED` 表示首轮已进入队列或已经处于活动状态。`ALREADY_EXISTS` 表示同一作者的作品收藏任务已存在。`COLLECT_PAUSED` 表示任务已保存，首轮被暂停规则跳过。`ENQUEUE_FAILED` 表示任务已保存，首轮入队失败。 |
| `runId` | string 或 null | 本次首轮运行记录 ID。缺少运行记录或重复提交时为 `null`。 |

```json
{
  "taskId": 123,
  "platformKey": "douyin",
  "authorUid": "MS4wLjABAAAA-example",
  "taskName": "示例作者",
  "initialFetchLimit": 20,
  "monitor": true,
  "monitorStatus": "SCHEDULED",
  "status": "QUEUED",
  "runId": "456"
}
```

入参校验失败或保存失败时返回 MCP 工具错误 `isError=true`，响应字段为 `ok=false`、`errorCode` 和面向用户的 `error`。`errorCode` 为 `INVALID_PROFILE_URL`、`INVALID_ARGUMENT` 或 `CREATE_FAILED`。

## 执行约定

- MCP 在本地从完整主页 URL 提取作者标识，匹配 `^MS4[A-Za-z0-9_-]{1,248}$`。预留 `post` 前缀所需的四个字符后，完整收藏来源可以写入 `originaladdress` 列。实际抓取和下载交给现有队列。
- 同一平台和 `post<secUid>` 命中现有任务时，返回其已保存字段及 `ALREADY_EXISTS`。重复提交只读取已有任务。新任务保存提交后再尝试手动入队，避免队列读取到未提交记录。
- `monitor=false` 时只走手动入队。现有通用收藏保存会为非监控任务注册一个到期后自移除的触发器，因此作者提交需要按监控设置选择是否注册。`monitor=true` 时检查调度注册结果，通过 `monitorStatus` 单独返回。
- 全局抓取暂停或入队失败时保留已保存任务并返回 `taskId`，可在后台确认后启动。复用现有收藏任务保存时的站点 DTK 同步设置。`monitor` 控制的是本地持续监控。

## 验收

- MCP 列出 `submit_douyin_author`，客户端只填一个合法 `profileUrl` 就能创建任务和提交首轮抓取。
- 普通追踪参数不会产生第二个任务。重复提交可定位原任务，且不生成第二次运行。
- 错误平台、作品路径、带作品 `modal_id` 的链接、短链与越界参数在创建任务前被拒绝。
- 默认提交首轮抓取并登记定时调度。显式传 `monitor: false` 时仅提交首轮。全局暂停、入队失败和监控注册失败分别通过返回字段识别。
