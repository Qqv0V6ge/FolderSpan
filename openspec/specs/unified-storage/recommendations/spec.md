# unified-storage/recommendations Specification

## Purpose

为上传和备份提供可解释的目标推荐，利用用户规则与已经取得的容量、权限和文件限制减少重复选择，同时保留手动决定，并真实呈现缺失或过期的信息。

## Requirements

### Requirement: Recommendations use known eligible storage information
系统 SHALL 根据用户偏好、文件大小、可写能力、授权状态、已知文件限制及可获得的容量推荐目标，并展示原因。已知不可用或不能容纳当前文件的目标 SHALL 排除；未知或过期信息 SHALL 明确标记，不得伪造容量、速度、价格或可用性。

#### Scenario: Large file exceeds one provider's known limit
- **WHEN** 上传文件超过某候选目标已知的单文件限制
- **THEN** 该目标不作为可执行推荐，界面说明排除原因并展示其他合格候选

#### Scenario: Quota is unavailable
- **WHEN** 后端没有提供容量信息
- **THEN** 推荐结果将容量标记为未知，不声称该目标肯定有足够空间

### Requirement: Users retain control of the target decision
推荐 SHALL 不自动上传或更改默认目标，用户 SHALL 能手动选择其他有效目标。提交任务前 SHALL 重新校验选择并固定目标快照；推荐计算 SHALL NOT 为排名而上传用户文件或将文件内容发送到外部推荐服务。

#### Scenario: User chooses another destination
- **WHEN** 用户选择了有效但未排首位的目标
- **THEN** 新任务使用用户选择，不在后台替换成推荐首位

#### Scenario: Recommendation becomes stale
- **WHEN** 用户提交前被推荐账号已失权或目标变为只读
- **THEN** 提交被阻止并显示当前原因，不自动改投其他账号
