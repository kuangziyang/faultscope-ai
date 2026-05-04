import React, { useEffect, useMemo, useState } from 'react';
import { createRoot } from 'react-dom/client';
import {
  Activity,
  BrainCircuit,
  Database,
  Edit3,
  FileSearch,
  GitBranch,
  Loader2,
  MessageSquare,
  Save,
  Send,
  Server,
  Settings,
  ShieldCheck,
  X
} from 'lucide-react';
import './styles.css';

type EvidenceItem = {
  id: string;
  sourceAgent: string;
  sourceTool: string;
  type: string;
  artifactKind?: string;
  stance?: string;
  evidenceGaps?: string[];
  acceptanceCriteria?: string[];
  task?: string;
  summary: string;
  excerpt: string;
  signals: string[];
  hypothesisIds: string[];
  confidence: number;
};

type AgentRun = {
  agentName: string;
  status: string;
  summary: string;
  hypotheses: string[];
  tasks: ToolTask[];
  reasoningNote: string;
};

type ToolTask = {
  targetAgent: string;
  taskKind?: string;
  objective: string;
  queries: string[];
  expectedSignals?: string[];
  hypothesisIds: string[];
  evidenceGaps?: string[];
  acceptanceCriteria?: string[];
};

type SupervisorRunView = {
  hypotheses: string[];
  tasks: ToolTask[];
  reasoningNote: string;
};

type EvidenceGroup = {
  id: string;
  title: string;
  priorityLabel: string;
  items: EvidenceItem[];
};

type HypothesisEvaluationView = {
  status: string;
  confidence: number;
  reasoningNote: string;
  nextTasks: ToolTask[];
};

type HypothesisRound = {
  index: number;
  commands: ToolTask[];
  toolRuns: AgentRun[];
  evidence: EvidenceItem[];
  evaluation: HypothesisEvaluationView | null;
};

type HypothesisAnalysis = {
  id: string;
  title: string;
  priorityLabel: string;
  status: string;
  confidence: number | null;
  evidenceCount: number;
  evidenceChain: EvidenceItem[];
  rounds: HypothesisRound[];
};

type AnalysisResult = {
  task: { id: string; status: string };
  report: {
    rootCause: string;
    confidence: number;
    evidenceChain: string[];
    repairSuggestions: string[];
    reportSummary: string;
  };
  evidence: EvidenceItem[];
  agentRuns: AgentRun[];
};

type AnalysisMessage = {
  id: string;
  role: 'USER' | 'ASSISTANT';
  content: string;
  createdAt: string;
};

type ConversationResult = {
  session: { id: string; status: string; title: string };
  messages: AnalysisMessage[];
  analysis: AnalysisResult | null;
  needsUserInput: boolean;
  question: string;
};

type AgentConfigItem = {
  agentName: string;
  key: string;
  value: string;
  description: string;
  secret: boolean;
};

const sample = `2026-05-03T20:23:31.007+08:00 ERROR 52812 --- [faultscope-demo-service] [troy-2066315072] com.alibaba.druid.pool.DruidDataSource   : abandon connection, owner thread: http-nio-8090-exec-1, open stackTrace
at com.alibaba.druid.pool.DruidDataSource.getConnection(DruidDataSource.java:1352)
at com.example.order.OrderService.resetDemoData(OrderService.java:32)`;

const iconFor = (agent: string) => {
  if (agent.includes('Supervisor')) return <BrainCircuit size={16} />;
  if (agent.includes('Log')) return <Activity size={16} />;
  if (agent.includes('Database')) return <Database size={16} />;
  if (agent.includes('Code')) return <GitBranch size={16} />;
  if (agent.includes('Redis')) return <Server size={16} />;
  if (agent.includes('Jvm')) return <FileSearch size={16} />;
  return <ShieldCheck size={16} />;
};

function App() {
  const [activeTab, setActiveTab] = useState<'analysis' | 'config'>('analysis');
  const [input, setInput] = useState(sample);
  const [conversation, setConversation] = useState<ConversationResult | null>(null);
  const [configs, setConfigs] = useState<AgentConfigItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [configMessage, setConfigMessage] = useState('');
  const [editingAgent, setEditingAgent] = useState<string | null>(null);
  const [detailItem, setDetailItem] = useState<EvidenceItem | null>(null);

  const result = conversation?.analysis ?? null;
  const evidenceGroups = useMemo(() => buildEvidenceGroups(result), [result]);
  const workItems = useMemo(() => buildWorkItems(result), [result]);
  const hypothesisAnalyses = useMemo(() => buildHypothesisAnalyses(result, evidenceGroups), [result, evidenceGroups]);
  const groupedConfigs = useMemo(() => groupConfigs(configs), [configs]);
  const isRunning = conversation?.session.status === 'RUNNING';

  useEffect(() => {
    loadConfigs();
  }, []);

  useEffect(() => {
    if (!conversation?.session.id || conversation.session.status !== 'RUNNING') {
      return undefined;
    }
    let cancelled = false;
    const sessionId = conversation.session.id;
    const loadSnapshot = async () => {
      try {
        const response = await fetch(`/api/analysis-sessions/${sessionId}`);
        if (!response.ok) {
          throw new Error(`HTTP ${response.status}`);
        }
        const next = await response.json();
        if (!cancelled) {
          setConversation(next);
        }
      } catch (err) {
        if (!cancelled) {
          setError(err instanceof Error ? `进度刷新失败：${err.message}` : '进度刷新失败');
        }
      }
    };
    const timer = window.setInterval(loadSnapshot, 1000);
    void loadSnapshot();
    return () => {
      cancelled = true;
      window.clearInterval(timer);
    };
  }, [conversation?.session.id, conversation?.session.status]);

  async function loadConfigs() {
    try {
      const response = await fetch('/api/agent-configs');
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      setConfigs(await response.json());
    } catch (err) {
      setConfigMessage(err instanceof Error ? `配置加载失败：${err.message}` : '配置加载失败');
    }
  }

  async function saveConfigs() {
    setSaving(true);
    setConfigMessage('');
    try {
      const response = await fetch('/api/agent-configs', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ items: configs })
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      setConfigs(await response.json());
      setConfigMessage('配置已保存，下一轮 Agent 调用会立即读取最新值。');
    } catch (err) {
      setConfigMessage(err instanceof Error ? `保存失败：${err.message}` : '保存失败');
    } finally {
      setSaving(false);
    }
  }

  async function submit() {
    setLoading(true);
    setError('');
    try {
      const endpoint = conversation?.session.id
        ? `/api/analysis-sessions/${conversation.session.id}/messages`
        : '/api/analysis-sessions';
      const response = await fetch(endpoint, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ input })
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      setConversation(await response.json());
      setInput('');
    } catch (err) {
      setError(err instanceof Error ? err.message : '提交失败');
    } finally {
      setLoading(false);
    }
  }

  function updateConfig(index: number, value: string) {
    setConfigs((current) => current.map((item, itemIndex) => itemIndex === index ? { ...item, value } : item));
  }

  const editingItems = editingAgent ? groupedConfigs[editingAgent] ?? [] : [];

  return (
    <main className="app-shell">
      <section className="topbar">
        <div>
          <h1>FaultScope AI</h1>
          <p>Supervisor Agent 多轮追问，工具 Agent 读取真实配置并执行取证。</p>
        </div>
        <div className="top-actions">
          <button className={activeTab === 'analysis' ? 'tab active' : 'tab'} onClick={() => setActiveTab('analysis')}>
            <MessageSquare size={16} />
            分析会话
          </button>
          <button className={activeTab === 'config' ? 'tab active' : 'tab'} onClick={() => setActiveTab('config')}>
            <Settings size={16} />
            Agent 配置
          </button>
          <div className="status-pill">{conversation?.session.status ?? 'READY'}</div>
        </div>
      </section>

      {activeTab === 'analysis' ? (
        <>
          <section className="workspace">
            <div className="panel input-panel">
              <div className="panel-title">对话输入</div>
              <div className="message-list">
                {(conversation?.messages ?? []).map((message) => (
                  <div className={message.role === 'USER' ? 'message user' : 'message assistant'} key={message.id}>
                    <strong>{message.role === 'USER' ? '你' : 'SupervisorAgent'}</strong>
                    <p>{message.content}</p>
                  </div>
                ))}
              </div>
              <textarea
                value={input}
                onChange={(event) => setInput(event.target.value)}
                placeholder={conversation ? '继续补充 traceId、代码目录、Git 地址、时间窗口等信息' : '粘贴错误日志、截图识别文本或故障描述'}
              />
              <button onClick={submit} disabled={loading || isRunning || input.trim().length === 0}>
                {(loading || isRunning) ? <Loader2 className="spin" size={17} /> : <Send size={17} />}
                {isRunning ? '分析进行中' : conversation ? '补充信息并继续' : '开始分析'}
              </button>
              {conversation?.needsUserInput && <div className="hint">{conversation.question}</div>}
              {error && <div className="error">{error}</div>}
            </div>

            <div className="panel trace-panel">
              <div className="panel-title">假设论证</div>
              <div className="trace-scroll">
                <div className="hypothesis-analysis-list">
                  {hypothesisAnalyses.map((hypothesis, index) => (
                    <HypothesisAnalysisCard
                      hypothesis={hypothesis}
                      defaultOpen={index === 0}
                      key={hypothesis.id}
                    />
                  ))}
                  {isRunning && <div className="live-indicator"><Loader2 className="spin" size={15} /> 正在等待下一步进度</div>}
                  {!result && <div className="empty">等待提交分析任务</div>}
                </div>
              </div>
            </div>

            <div className="panel report-panel">
              <div className="panel-title">根因报告</div>
              {result ? (
                <div className="report-scroll">
                  <div className="confidence">{Math.round(result.report.confidence * 100)}%</div>
                  <h2>{result.report.rootCause}</h2>
                  {result.report.reportSummary && (
                    <details className="report-summary-details">
                      <summary>报告生成摘要</summary>
                      <pre className="report-summary">{result.report.reportSummary}</pre>
                    </details>
                  )}
                  <div className="section-label">修复建议</div>
                  <ul>
                    {result.report.repairSuggestions.map((item) => <li key={item}>{item}</li>)}
                  </ul>
                  {isRunning && <div className="live-indicator"><Loader2 className="spin" size={15} /> 最终报告生成中</div>}
                </div>
              ) : (
                <div className="empty">报告将在分析完成后生成</div>
              )}
            </div>
          </section>

          <section className="evidence-band">
            <div className="panel evidence-panel">
              <div className="panel-title">证据板</div>
              <div className="evidence-list">
                {evidenceGroups.map((group) => (
                  <section className="hypothesis-evidence-group" key={group.id}>
                    <div className="hypothesis-group-head">
                      <strong>{group.id}</strong>
                      <span>{group.title}</span>
                      <b>{group.priorityLabel}</b>
                      <em>{group.items.length} 条有效证据</em>
                    </div>
                    <div className="hypothesis-evidence-items">
                      {group.items.length > 0 ? group.items.map((item) => (
                        <article className="evidence-card" key={item.id}>
                          <div className="evidence-head">
                            <div className="evidence-agent">
                              <span className="trace-icon">{iconFor(item.sourceAgent)}</span>
                              <span>{item.sourceAgent}</span>
                            </div>
                            <strong>{item.sourceTool} · {Math.round(item.confidence * 100)}%</strong>
                          </div>
                          <div className="hypothesis-row">
                            <span>归属假设</span>
                            {hypothesisIds(item).map((id) => <strong className="hypothesis-chip" key={id}>{id}</strong>)}
                            <strong className={stanceClass(item)}>{stanceLabel(item.stance)}</strong>
                          </div>
                          <div className="evidence-columns">
                            <EvidenceField label="总控下达的任务" value={evidenceTask(item)} />
                            <EvidenceField label="证据判断" value={evidenceResult(item)} strong />
                          </div>
                          {(item.evidenceGaps?.length ?? 0) > 0 && <EvidenceField label="证据缺口" value={item.evidenceGaps!.join('、')} />}
                          {(item.acceptanceCriteria?.length ?? 0) > 0 && <EvidenceField label="命中标准" value={item.acceptanceCriteria!.join('、')} />}
                          <div className="signals">
                            {item.signals.map((signal) => <span key={signal}>{signal}</span>)}
                          </div>
                          <button className="detail-button" onClick={() => setDetailItem(item)}>
                            查看关键详情
                          </button>
                        </article>
                      )) : (
                        <div className="empty-evidence">当前假设还没有形成有效证据，只有执行记录不会进入证据板。</div>
                      )}
                    </div>
                  </section>
                ))}
                {(result?.evidence ?? []).filter(isEvidenceItem).length === 0 && <div className="empty">等待满足命中标准的有效证据</div>}
              </div>
            </div>
          </section>
          <section className="evidence-band">
            <div className="panel evidence-panel">
              <div className="panel-title">工作记录</div>
              <div className="work-list">
                {workItems.length > 0 ? workItems.map((item) => (
                  <article className="work-card" key={item.id}>
                    <div className="evidence-head">
                      <div className="evidence-agent">
                        <span className="trace-icon">{iconFor(item.sourceAgent)}</span>
                        <span>{item.sourceAgent}</span>
                      </div>
                      <strong>{item.sourceTool} · {Math.round(item.confidence * 100)}%</strong>
                    </div>
                    <p>{evidenceTask(item)}</p>
                    <small>{evidenceResult(item)}</small>
                    <button className="detail-button" onClick={() => setDetailItem(item)}>
                      查看执行详情
                    </button>
                  </article>
                )) : (
                  <div className="empty">等待 Agent 执行任务</div>
                )}
              </div>
            </div>
          </section>
          {detailItem && (
            <div className="modal-backdrop" role="presentation" onMouseDown={() => setDetailItem(null)}>
              <section className="evidence-modal" role="dialog" aria-modal="true" onMouseDown={(event) => event.stopPropagation()}>
                <div className="modal-head">
                  <div className="agent-name">
                    <span className="trace-icon">{iconFor(detailItem.sourceAgent)}</span>
                    <div>
                      <strong>{detailItem.sourceAgent} {isEvidenceItem(detailItem) ? '证据详情' : '工作记录详情'}</strong>
                      <small>{detailItem.sourceTool} · {hypothesisLabel(detailItem)}</small>
                    </div>
                  </div>
                  <button className="close-button" onClick={() => setDetailItem(null)} aria-label="关闭">
                    <X size={18} />
                  </button>
                </div>
                <div className="modal-body evidence-modal-body">
                  <EvidenceField label="总控下达的任务" value={evidenceTask(detailItem)} />
                  <EvidenceField label={isEvidenceItem(detailItem) ? '证据判断' : '执行结果'} value={detailItem.summary} strong />
                  {(detailItem.evidenceGaps?.length ?? 0) > 0 && <EvidenceField label="证据缺口" value={detailItem.evidenceGaps!.join('、')} />}
                  {(detailItem.acceptanceCriteria?.length ?? 0) > 0 && <EvidenceField label="命中标准" value={detailItem.acceptanceCriteria!.join('、')} />}
                  <div className="section-label">关键详情</div>
                  <pre className="detail-pre">{detailItem.excerpt || '该证据没有返回更多详情。'}</pre>
                  <div className="section-label">证据信号</div>
                  <div className="signals">
                    {detailItem.signals.map((signal) => <span key={signal}>{signal}</span>)}
                  </div>
                </div>
              </section>
            </div>
          )}
        </>
      ) : (
        <section className="config-shell">
          <div className="panel config-toolbar">
            <div>
              <div className="panel-title">Agent 能力配置</div>
              <p>这些配置持久化在 MySQL。总控决定查什么，领域 Agent 根据 tools、MCP、skills 自主规划怎么查。</p>
            </div>
            <button onClick={saveConfigs} disabled={saving}>
              {saving ? <Loader2 className="spin" size={17} /> : <Save size={17} />}
              保存配置
            </button>
          </div>
          {configMessage && <div className="config-message">{configMessage}</div>}
          <div className="agent-table panel">
            <div className="agent-table-head">
              <span>Agent</span>
              <span>状态</span>
              <span>模型</span>
              <span>工具 / MCP / Skills</span>
              <span>操作</span>
            </div>
            {Object.entries(groupedConfigs).map(([agentName, items]) => (
              <div className="agent-row" key={agentName}>
                <div className="agent-name">
                  <span className="trace-icon">{iconFor(agentName)}</span>
                  <div>
                    <strong>{agentName}</strong>
                    <small>{agentSummary(agentName)}</small>
                  </div>
                </div>
                <span className={valueOf(items, 'enabled') === 'false' ? 'state-pill off' : 'state-pill on'}>
                  {valueOf(items, 'enabled') === 'false' ? '停用' : '启用'}
                </span>
                <div className="agent-model">
                  <span>{agentName === 'Model' ? valueOf(items, 'provider') : '使用全局模型'}</span>
                  <small>{agentName === 'Model' ? valueOf(items, 'model') : '由 Model 配置统一控制'}</small>
                </div>
                <div className="capability-counts">
                  <span>Tools {jsonCount(valueOf(items, 'tools'))}</span>
                  <span>MCP {jsonCount(valueOf(items, 'mcpServers'))}</span>
                  <span>Skills {jsonCount(valueOf(items, 'skills'))}</span>
                </div>
                <button className="icon-button" onClick={() => setEditingAgent(agentName)}>
                  <Edit3 size={16} />
                  编辑
                </button>
              </div>
            ))}
          </div>
          {editingAgent && (
            <div className="modal-backdrop" role="presentation" onMouseDown={() => setEditingAgent(null)}>
              <section className="agent-modal" role="dialog" aria-modal="true" onMouseDown={(event) => event.stopPropagation()}>
                <div className="modal-head">
                  <div className="agent-name">
                    <span className="trace-icon">{iconFor(editingAgent)}</span>
                    <div>
                      <strong>{editingAgent}</strong>
                      <small>{agentSummary(editingAgent)}</small>
                    </div>
                  </div>
                  <button className="close-button" onClick={() => setEditingAgent(null)} aria-label="关闭">
                    <X size={18} />
                  </button>
                </div>
                <div className="modal-body">
                  <ConfigSection title="基础配置" items={editingItems.filter(({ item }) => basicKeys.has(item.key))} updateConfig={updateConfig} />
                  <ConfigSection title="业务配置" items={editingItems.filter(({ item }) => !basicKeys.has(item.key) && !capabilityKeys.has(item.key))} updateConfig={updateConfig} />
                  <ConfigSection title="Tools" items={editingItems.filter(({ item }) => item.key === 'tools')} updateConfig={updateConfig} large />
                  <ConfigSection title="MCP" items={editingItems.filter(({ item }) => item.key === 'mcpServers')} updateConfig={updateConfig} large />
                  <ConfigSection title="Skills" items={editingItems.filter(({ item }) => item.key === 'skills')} updateConfig={updateConfig} large />
                </div>
                <div className="modal-actions">
                  <button className="secondary-button" onClick={() => setEditingAgent(null)}>完成编辑</button>
                  <button onClick={saveConfigs} disabled={saving}>
                    {saving ? <Loader2 className="spin" size={17} /> : <Save size={17} />}
                    保存到数据库
                  </button>
                </div>
              </section>
            </div>
          )}
        </section>
      )}
    </main>
  );
}

const basicKeys = new Set(['enabled', 'maxToolSteps', 'systemPrompt']);
const capabilityKeys = new Set(['tools', 'mcpServers', 'skills']);

function ConfigSection({
  title,
  items,
  updateConfig,
  large = false
}: {
  title: string;
  items: Array<{ item: AgentConfigItem; index: number }>;
  updateConfig: (index: number, value: string) => void;
  large?: boolean;
}) {
  if (items.length === 0) {
    return null;
  }
  return (
    <section className="config-section">
      <h2>{title}</h2>
      <div className={large ? 'config-fields large' : 'config-fields'}>
        {items.map(({ item, index }) => (
          <label className="config-field" key={`${item.agentName}-${item.key}`}>
            <span>{item.key}</span>
            <small>{item.description}</small>
            {large || item.key === 'systemPrompt' ? (
              <textarea
                className="config-textarea"
                value={item.value ?? ''}
                onChange={(event) => updateConfig(index, event.target.value)}
              />
            ) : (
              <input
                type={item.secret ? 'password' : 'text'}
                value={item.value ?? ''}
                onChange={(event) => updateConfig(index, event.target.value)}
              />
            )}
          </label>
        ))}
      </div>
    </section>
  );
}

function EvidenceField({ label, value, strong = false }: { label: string; value: string; strong?: boolean }) {
  return (
    <div className={strong ? 'evidence-field strong' : 'evidence-field'}>
      <span>{label}</span>
      <p>{value}</p>
    </div>
  );
}

function HypothesisAnalysisCard({
  hypothesis,
  defaultOpen
}: {
  hypothesis: HypothesisAnalysis;
  defaultOpen: boolean;
}) {
  return (
    <details className="hypothesis-analysis-card" open={defaultOpen}>
      <summary>
        <div className="hypothesis-summary-main">
          <strong>{hypothesis.id}</strong>
          <span>{hypothesis.title}</span>
        </div>
        <div className="hypothesis-summary-meta">
          <b>{hypothesis.priorityLabel}</b>
          <em>{hypothesis.status}</em>
          {hypothesis.confidence !== null && <small>{Math.round(hypothesis.confidence * 100)}%</small>}
          <small>{hypothesis.rounds.length} 轮</small>
          <small>{hypothesis.evidenceCount} 条证据</small>
        </div>
      </summary>
      <div className="hypothesis-rounds">
        {hypothesis.rounds.length > 0 ? hypothesis.rounds.map((round) => (
          <section className="reasoning-round" key={`${hypothesis.id}-${round.index}`}>
            <div className="round-head">
              <strong>第 {round.index} 轮论证</strong>
              <span>{round.commands.length} 个取证命令</span>
              <span>{round.toolRuns.length} 个工具反馈</span>
            </div>
            <div className="round-grid">
              <div className="round-column">
                <div className="section-label">总控下达的取证命令</div>
                {round.commands.length > 0 ? round.commands.map((task, index) => (
                  <article className="round-task" key={`${task.targetAgent}-${task.objective}-${index}`}>
                    <div className="task-heading">
                      <strong>{task.targetAgent}</strong>
                      <span>{taskKindLabel(task.taskKind)}</span>
                    </div>
                    <p>{task.objective}</p>
                    {(task.evidenceGaps?.length ?? 0) > 0 && <small>证据缺口：{task.evidenceGaps!.join('、')}</small>}
                    {(task.acceptanceCriteria?.length ?? 0) > 0 && <small>命中标准：{task.acceptanceCriteria!.join('、')}</small>}
                    {task.queries.length > 0 && <small>查询：{task.queries.join('、')}</small>}
                  </article>
                )) : <p className="muted-text">本轮没有新增取证命令。</p>}
              </div>
              <div className="round-column">
                <div className="section-label">工具 Agent 反馈</div>
                {round.toolRuns.length > 0 ? round.toolRuns.map((run, index) => (
                  <article className="round-tool" key={`${run.agentName}-${index}`}>
                    <span className="trace-icon">{iconFor(run.agentName)}</span>
                    <div>
                      <strong>{run.agentName}</strong>
                      <p>{compactRunSummary(run.summary)}</p>
                    </div>
                  </article>
                )) : <p className="muted-text">本轮尚未收到工具反馈。</p>}
              </div>
              <div className="round-column">
                <div className="section-label">证据链</div>
                {round.evidence.length > 0 ? round.evidence.map((item, index) => (
                  <article className="evidence-chain-item" key={`${item.id}-${index}`}>
                    <div className="evidence-header">
                      <strong>{item.sourceAgent}</strong>
                      <span className={stanceClass(item)}>{item.stance || 'NEUTRAL'}</span>
                    </div>
                    <p className="evidence-summary">{item.summary}</p>
                    {item.signals.length > 0 && <small>信号：{item.signals.join(', ')}</small>}
                  </article>
                )) : <p className="muted-text">当前假设暂无关联证据。</p>}
              </div>
            </div>
            <div className="round-evaluation">
              <div className="section-label">阶段性判断</div>
              {round.evaluation ? (
                <>
                  <div className="evaluation-meta">
                    <strong>{round.evaluation.status}</strong>
                    <span>{Math.round(round.evaluation.confidence * 100)}%</span>
                    <em>{round.evaluation.nextTasks.length > 0 ? `追加 ${round.evaluation.nextTasks.length} 个命令` : '未追加取证'}</em>
                  </div>
                  <p>{round.evaluation.reasoningNote}</p>
                </>
              ) : (
                <p className="muted-text">等待总控对当前假设做阶段性评估。</p>
              )}
            </div>
          </section>
        )) : (
          <div className="empty-evidence">当前假设还没有进入论证轮次。</div>
        )}
      </div>
    </details>
  );
}

function SupervisorRunSummary({ run }: { run: AgentRun }) {
  const parsed = structuredSupervisorRun(run);
  if (!parsed) {
    return <p>{compactRunSummary(run.summary)}</p>;
  }
  return (
    <div className="supervisor-summary">
      <div className="summary-title">{run.summary}</div>
      <div className="summary-section">
        <span>假设</span>
        {parsed.hypotheses.length > 0 ? (
          <ul>
            {parsed.hypotheses.map((item) => <li key={item}>{item}</li>)}
          </ul>
        ) : (
          <p>本轮没有新增假设。</p>
        )}
      </div>
      <div className="summary-section">
        <span>取证命令</span>
        {parsed.tasks.length > 0 ? (
          <ul>
            {parsed.tasks.map((task, index) => (
              <li key={`${task.targetAgent}-${task.objective}-${index}`}>
                <strong>{task.targetAgent}</strong>
                <span>{taskKindLabel(task.taskKind)}</span>
                <em>{hypothesisList(task.hypothesisIds)}</em>
                <p>{task.objective}</p>
                {(task.evidenceGaps?.length ?? 0) > 0 && <small>证据缺口：{task.evidenceGaps!.join('、')}</small>}
                {(task.acceptanceCriteria?.length ?? 0) > 0 && <small>命中标准：{task.acceptanceCriteria!.join('、')}</small>}
                {task.queries.length > 0 && <small>查询：{task.queries.join('、')}</small>}
              </li>
            ))}
          </ul>
        ) : (
          <p>无工具调用</p>
        )}
      </div>
      <div className="summary-section">
        <span>推理说明</span>
        <p>{parsed.reasoningNote}</p>
      </div>
    </div>
  );
}

function groupConfigs(configs: AgentConfigItem[]) {
  return configs.reduce<Record<string, Array<{ item: AgentConfigItem; index: number }>>>((groups, item, index) => {
    groups[item.agentName] = groups[item.agentName] ?? [];
    groups[item.agentName].push({ item, index });
    return groups;
  }, {});
}

function valueOf(items: Array<{ item: AgentConfigItem; index: number }>, key: string) {
  return items.find(({ item }) => item.key === key)?.item.value ?? '';
}

function compactRunSummary(value: string) {
  const normalized = value.replace(/\s+/g, ' ').trim();
  return normalized;
}

function compactEvidenceSummary(value: string) {
  const normalized = value.replace(/\s+/g, ' ').replace(/\*\*/g, '').trim();
  return normalized;
}

function evidenceTask(item: EvidenceItem) {
  const task = item.task?.trim();
  if (task) {
    return task;
  }
  return item.sourceAgent === 'InputAgent' ? '解析用户输入并提取初始异常信号' : '未记录取证任务';
}

function evidenceResult(item: EvidenceItem) {
  return compactEvidenceSummary(item.summary);
}

function buildEvidenceGroups(result: AnalysisResult | null): EvidenceGroup[] {
  if (!result) {
    return [];
  }
  const catalog = new Map<string, string>();
  result.agentRuns
    .flatMap((run) => run.hypotheses ?? [])
    .forEach((hypothesis, index) => {
      const id = hypothesisIdFromText(hypothesis, index + 1);
      const current = catalog.get(id);
      if (!current || current === id || hypothesis.length > current.length) {
        catalog.set(id, hypothesis);
      }
    });
  const groups = new Map<string, EvidenceItem[]>();
  result.evidence.filter(isEvidenceItem).forEach((item) => {
    hypothesisIds(item).forEach((id) => {
      groups.set(id, groups.get(id) ?? []);
      groups.get(id)!.push(item);
    });
  });
  const orderedIds = [
    ...Array.from(catalog.keys()),
    ...Array.from(groups.keys()).filter((id) => !catalog.has(id))
  ].sort(compareHypothesisId);
  return orderedIds.map((id, index) => ({
      id,
      title: catalog.get(id) ?? id,
      priorityLabel: index === 0 ? '最高可能候选' : `第 ${index + 1} 候选`,
      items: groups.get(id) ?? []
    }));
}

function buildWorkItems(result: AnalysisResult | null) {
  if (!result) {
    return [];
  }
  return result.evidence.filter((item) => !isEvidenceItem(item));
}

function isEvidenceItem(item: EvidenceItem) {
  return (item.artifactKind ?? 'WORK_LOG').toUpperCase() === 'EVIDENCE';
}

function stanceLabel(value?: string) {
  switch ((value ?? 'NEUTRAL').toUpperCase()) {
    case 'SUPPORTS':
      return '支持';
    case 'REFUTES':
      return '反驳';
    default:
      return '中性';
  }
}

function stanceClass(item: EvidenceItem) {
  return `stance-chip stance-${(item.stance ?? 'NEUTRAL').toLowerCase()}`;
}

function buildHypothesisAnalyses(result: AnalysisResult | null, evidenceGroups: EvidenceGroup[]): HypothesisAnalysis[] {
  if (!result) {
    return [];
  }
  const analyses = new Map<string, HypothesisAnalysis>();
  evidenceGroups.forEach((group) => {
    analyses.set(group.id, {
      id: group.id,
      title: group.title,
      priorityLabel: group.priorityLabel,
      status: '待论证',
      confidence: null,
      evidenceCount: group.items.length,
      evidenceChain: [],
      rounds: []
    });
  });

  // 收集每个假设的证据链
  const evidenceByHypothesis = new Map<string, EvidenceItem[]>();
  result.evidence.filter(isEvidenceItem).forEach((item) => {
    const ids = item.hypothesisIds?.length ? item.hypothesisIds : ['未绑定假设'];
    ids.forEach((id) => {
      evidenceByHypothesis.set(id, [...(evidenceByHypothesis.get(id) ?? []), item]);
    });
  });

  const plannedTasksByHypothesis = new Map<string, ToolTask[]>();
  result.agentRuns
    .filter((run) => run.agentName.includes('Supervisor'))
    .flatMap((run) => run.tasks ?? [])
    .forEach((task) => {
      const ids = task.hypothesisIds?.length ? task.hypothesisIds : ['未绑定假设'];
      ids.forEach((id) => {
        plannedTasksByHypothesis.set(id, plannedTasksByHypothesis.get(id) ?? []);
        plannedTasksByHypothesis.get(id)!.push(task);
        ensureHypothesisAnalysis(analyses, id);
      });
    });

  let currentHypothesisId = '';
  const pendingCommandsByHypothesis = new Map<string, ToolTask[]>();
  for (const run of result.agentRuns) {
    const startId = parseStartHypothesisId(run.summary);
    if (startId) {
      currentHypothesisId = startId;
      const analysis = ensureHypothesisAnalysis(analyses, startId);
      const round = ensureOpenRound(analysis);
      if (round.commands.length === 0) {
        round.commands.push(...uniqueTasks(plannedTasksByHypothesis.get(startId) ?? []));
      }
      analysis.status = '论证中';
      continue;
    }

    const evaluation = parseHypothesisEvaluation(run);
    if (evaluation) {
      currentHypothesisId = evaluation.hypothesisId;
      const analysis = ensureHypothesisAnalysis(analyses, evaluation.hypothesisId);
      const round = ensureOpenRound(analysis);
      round.evaluation = {
        status: statusLabel(evaluation.status),
        confidence: evaluation.confidence,
        reasoningNote: run.reasoningNote || '未记录本轮判断说明',
        nextTasks: run.tasks ?? []
      };
      if ((run.tasks ?? []).length > 0) {
        pendingCommandsByHypothesis.set(evaluation.hypothesisId, uniqueTasks(run.tasks));
      }
      analysis.status = statusLabel(evaluation.status);
      analysis.confidence = evaluation.confidence;
      continue;
    }

    if (!run.agentName.includes('Supervisor') && currentHypothesisId) {
      const analysis = ensureHypothesisAnalysis(analyses, currentHypothesisId);
      const round = ensureOpenRound(analysis);
      if (round.commands.length === 0) {
        round.commands.push(...(pendingCommandsByHypothesis.get(currentHypothesisId) ?? []));
        pendingCommandsByHypothesis.delete(currentHypothesisId);
      }
      round.toolRuns.push(run);
    }
  }

  return Array.from(analyses.values())
    .sort((left, right) => compareHypothesisId(left.id, right.id));
}

function ensureHypothesisAnalysis(analyses: Map<string, HypothesisAnalysis>, id: string) {
  const existing = analyses.get(id);
  if (existing) {
    return existing;
  }
  const created: HypothesisAnalysis = {
    id,
    title: id,
    priorityLabel: id === 'H1' ? '最高可能候选' : `第 ${hypothesisNumber(id)} 候选`,
    status: '待论证',
    confidence: null,
    evidenceCount: 0,
    evidenceChain: [],
    rounds: []
  };
  analyses.set(id, created);
  return created;
}

function ensureOpenRound(analysis: HypothesisAnalysis) {
  const last = analysis.rounds.at(-1);
  if (last && !last.evaluation) {
    return last;
  }
  const created: HypothesisRound = {
    index: analysis.rounds.length + 1,
    commands: [],
    toolRuns: [],
    evidence: analysis.evidenceChain,
    evaluation: null
  };
  analysis.rounds.push(created);
  return created;
}

function parseStartHypothesisId(summary: string) {
  return summary.match(/^开始论证\s+(H\d+)/)?.[1] ?? '';
}

function parseHypothesisEvaluation(run: AgentRun) {
  if (!run.agentName.includes('Supervisor')) {
    return null;
  }
  const matched = run.summary.match(/(H\d+)\s+论证结果：([A-Z_]+)；置信度：(\d+)%/);
  if (!matched) {
    return null;
  }
  return {
    hypothesisId: matched[1],
    status: matched[2],
    confidence: Number(matched[3]) / 100
  };
}

function statusLabel(status: string) {
  const labels: Record<string, string> = {
    SUPPORTED: '已支持',
    REFUTED: '已反驳',
    INSUFFICIENT: '证据不足',
    CAPABILITY_INSUFFICIENT: '能力不足，已跳过'
  };
  return labels[status] ?? status;
}

function uniqueTasks(tasks: ToolTask[]) {
  const seen = new Set<string>();
  return tasks.filter((task) => {
    const key = `${task.targetAgent}|${task.taskKind ?? ''}|${task.objective}|${task.queries.join(',')}|${(task.evidenceGaps ?? []).join(',')}`;
    if (seen.has(key)) {
      return false;
    }
    seen.add(key);
    return true;
  });
}

function taskKindLabel(value?: string) {
  switch ((value ?? 'QUERY').toUpperCase()) {
    case 'STATISTICS':
      return '统计';
    case 'VERIFICATION':
      return '验证';
    case 'JUDGEMENT':
      return '判定';
    default:
      return '查询';
  }
}

function hypothesisIds(item: EvidenceItem) {
  return item.hypothesisIds?.length ? item.hypothesisIds : ['未绑定假设'];
}

function hypothesisLabel(item: EvidenceItem) {
  return hypothesisIds(item).join('、');
}

function hypothesisList(ids?: string[]) {
  return ids && ids.length > 0 ? ids.join('、') : '未绑定假设';
}

function hypothesisIdFromText(text: string, fallbackIndex: number) {
  return text.match(/\bH\d+\b/)?.[0] ?? `H${fallbackIndex}`;
}

function compareHypothesisId(left: string, right: string) {
  return hypothesisNumber(left) - hypothesisNumber(right);
}

function hypothesisNumber(id: string) {
  const matched = id.match(/\d+/)?.[0];
  return matched ? Number(matched) : Number.MAX_SAFE_INTEGER;
}

function structuredSupervisorRun(run: AgentRun): SupervisorRunView | null {
  if ((run.hypotheses?.length ?? 0) > 0 || (run.tasks?.length ?? 0) > 0 || (run.reasoningNote?.trim().length ?? 0) > 0) {
    return {
      hypotheses: run.hypotheses ?? [],
      tasks: run.tasks ?? [],
      reasoningNote: run.reasoningNote?.trim() || '未记录推理说明'
    };
  }
  return parseLegacySupervisorSummary(run.summary);
}

function parseLegacySupervisorSummary(summary: string): SupervisorRunView | null {
  const jsonStart = summary.indexOf('{');
  const jsonEnd = summary.lastIndexOf('}');
  if (jsonStart < 0 || jsonEnd <= jsonStart) {
    return null;
  }
  try {
    const parsed = JSON.parse(summary.slice(jsonStart, jsonEnd + 1));
    const hypotheses = Array.isArray(parsed.hypotheses)
      ? parsed.hypotheses.filter((item: unknown): item is string => typeof item === 'string')
      : [];
    const tasks = Array.isArray(parsed.tasks)
      ? parsed.tasks.map((task: any) => ({
        targetAgent: typeof task.targetAgent === 'string' ? task.targetAgent : 'UnknownAgent',
        taskKind: typeof task.taskKind === 'string' ? task.taskKind : 'QUERY',
        objective: typeof task.objective === 'string' ? task.objective : '未记录目标',
        queries: Array.isArray(task.queries) ? task.queries.filter((item: unknown): item is string => typeof item === 'string') : [],
        hypothesisIds: Array.isArray(task.hypothesisIds)
          ? task.hypothesisIds.filter((item: unknown): item is string => typeof item === 'string')
          : [],
        evidenceGaps: Array.isArray(task.evidenceGaps)
          ? task.evidenceGaps.filter((item: unknown): item is string => typeof item === 'string')
          : [],
        acceptanceCriteria: Array.isArray(task.acceptanceCriteria)
          ? task.acceptanceCriteria.filter((item: unknown): item is string => typeof item === 'string')
          : []
      }))
      : [];
    const reasoningNote = typeof parsed.reasoningNote === 'string' ? parsed.reasoningNote : '未记录推理说明';
    return { hypotheses, tasks, reasoningNote };
  } catch {
    return null;
  }
}

function jsonCount(value: string) {
  if (!value) {
    return 0;
  }
  try {
    const parsed = JSON.parse(value);
    return Array.isArray(parsed) ? parsed.length : 1;
  } catch {
    return value.split(',').filter((item) => item.trim().length > 0).length;
  }
}

function agentSummary(agentName: string) {
  const summaries: Record<string, string> = {
    Model: '全局模型连接与推理参数',
    SupervisorAgent: '负责假设、取证编排和最终归因',
    CodeAgent: '根据总控目标自主规划代码检索',
    LogAgent: '把取证目标翻译为 Loki 查询',
    DatabaseAgent: '执行 MySQL 事务、锁和会话取证',
    RedisAgent: '执行 Redis 内存与慢命令取证',
    KnowledgeAgent: '检索本地知识库',
    JvmOomAgent: '执行 JVM 与 MAT 取证'
  };
  return summaries[agentName] ?? '自定义 Agent 能力配置';
}

createRoot(document.getElementById('root')!).render(<App />);
