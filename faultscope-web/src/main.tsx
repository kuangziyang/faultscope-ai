import React, { useEffect, useMemo, useState } from 'react';
import { createRoot } from 'react-dom/client';
import {
  Activity,
  BookOpen,
  BrainCircuit,
  Database,
  Edit3,
  Bug,
  FileSearch,
  GitBranch,
  Loader2,
  MessageSquare,
  Plus,
  Save,
  Send,
  Server,
  Settings,
  ShieldCheck,
  Trash2,
  X
} from 'lucide-react';
import './styles.css';

type EvidenceItem = {
  id: string;
  sourceAgent: string;
  sourceTool: string;
  type: string;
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
  debugTraces: DebugTraceEvent[];
};

type DebugTraceEvent = {
  id: string;
  phase: string;
  agentName: string;
  action: string;
  inputPreview: string;
  outputPreview: string;
  fullInput: string;
  fullOutput: string;
  elapsedMs: number;
  status: string;
  error: string;
  createdAt: string;
};

type AgentDebugRequest = {
  targetAgent: string;
  taskKind: string;
  objective: string;
  queries: string[];
  expectedSignals: string[];
  hypothesisIds: string[];
  evidenceGaps: string[];
  acceptanceCriteria: string[];
  input: string;
};

type AgentDebugResult = {
  summary: string;
  evidence: EvidenceItem[];
  debugTraces: DebugTraceEvent[];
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

type PromptTemplateItem = {
  templateKey: string;
  title: string;
  description: string;
  resourcePath: string;
  content: string;
};

type KnowledgeDocument = {
  id: number | null;
  title: string;
  tags: string;
  summary: string;
  symptoms: string;
  mechanisms: string;
  hypotheses: string;
  evidenceGaps: string;
  investigationSteps: string;
  acceptanceCriteria: string;
  antiPatterns: string;
  content: string;
  enabled: boolean;
};

type DetailView = {
  title: string;
  subtitle: string;
  badge?: string;
  sections: Array<{
    title: string;
    body?: string;
    items?: string[];
    code?: string;
  }>;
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
  const [configView, setConfigView] = useState<'agents' | 'prompts' | 'knowledge'>('agents');
  const [input, setInput] = useState(sample);
  const [conversation, setConversation] = useState<ConversationResult | null>(null);
  const [configs, setConfigs] = useState<AgentConfigItem[]>([]);
  const [promptTemplates, setPromptTemplates] = useState<PromptTemplateItem[]>([]);
  const [knowledgeDocuments, setKnowledgeDocuments] = useState<KnowledgeDocument[]>([]);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [configMessage, setConfigMessage] = useState('');
  const [editingAgent, setEditingAgent] = useState<string | null>(null);
  const [detailView, setDetailView] = useState<DetailView | null>(null);
  const [showDebug, setShowDebug] = useState(false);
  const [showAgentDebug, setShowAgentDebug] = useState(false);

  const result = conversation?.analysis ?? null;
  const evidenceGroups = useMemo(() => buildEvidenceGroups(result), [result]);
  const hypothesisAnalyses = useMemo(() => buildHypothesisAnalyses(result, evidenceGroups), [result, evidenceGroups]);
  const groupedConfigs = useMemo(() => groupConfigs(configs), [configs]);
  const isRunning = conversation?.session.status === 'RUNNING';

  useEffect(() => {
    loadConfigs();
    loadPromptTemplates();
    loadKnowledgeDocuments();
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

  async function loadPromptTemplates() {
    try {
      const response = await fetch('/api/prompt-templates');
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      setPromptTemplates(await response.json());
    } catch (err) {
      setConfigMessage(err instanceof Error ? `Prompt 加载失败：${err.message}` : 'Prompt 加载失败');
    }
  }

  async function savePromptTemplates() {
    setSaving(true);
    setConfigMessage('');
    try {
      const response = await fetch('/api/prompt-templates', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ items: promptTemplates })
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      setPromptTemplates(await response.json());
      setConfigMessage('Prompt 模板已保存，下一轮模型调用会读取数据库模板。');
    } catch (err) {
      setConfigMessage(err instanceof Error ? `Prompt 保存失败：${err.message}` : 'Prompt 保存失败');
    } finally {
      setSaving(false);
    }
  }

  async function loadKnowledgeDocuments() {
    try {
      const response = await fetch('/api/knowledge-documents');
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      const items = await response.json();
      setKnowledgeDocuments(items.map(normalizeKnowledgeDocument));
    } catch (err) {
      setConfigMessage(err instanceof Error ? `知识库加载失败：${err.message}` : '知识库加载失败');
    }
  }

  async function saveKnowledgeDocuments() {
    setSaving(true);
    setConfigMessage('');
    try {
      const response = await fetch('/api/knowledge-documents', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ items: knowledgeDocuments })
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      const items = await response.json();
      setKnowledgeDocuments(items.map(normalizeKnowledgeDocument));
      setConfigMessage('知识库已保存，下一轮总控生成假设前会检索启用文档。');
    } catch (err) {
      setConfigMessage(err instanceof Error ? `知识库保存失败：${err.message}` : '知识库保存失败');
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

  function updatePromptTemplate(index: number, content: string) {
    setPromptTemplates((current) => current.map((item, itemIndex) => itemIndex === index ? { ...item, content } : item));
  }

  function updateKnowledgeDocument(index: number, patch: Partial<KnowledgeDocument>) {
    setKnowledgeDocuments((current) => current.map((item, itemIndex) => itemIndex === index ? { ...item, ...patch } : item));
  }

  function addKnowledgeDocument() {
    setKnowledgeDocuments((current) => [
      {
        id: null,
        title: '新知识条目',
        tags: 'java,故障排查',
        summary: '',
        symptoms: '',
        mechanisms: '',
        hypotheses: '',
        evidenceGaps: '',
        investigationSteps: '',
        acceptanceCriteria: '',
        antiPatterns: '',
        content: '',
        enabled: true
      },
      ...current
    ]);
  }

  async function deleteKnowledgeDocument(index: number) {
    const document = knowledgeDocuments[index];
    if (document?.id) {
      await fetch(`/api/knowledge-documents/${document.id}`, { method: 'DELETE' });
    }
    setKnowledgeDocuments((current) => current.filter((_, itemIndex) => itemIndex !== index));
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
          <button className="tab" onClick={() => setShowDebug(true)}>
            <Bug size={16} />
            Debug
          </button>
          <button className="tab" onClick={() => setShowAgentDebug(true)}>
            <BrainCircuit size={16} />
            子Agent调试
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

            <div className="panel reasoning-panel">
              <div className="panel-title">假设论证工作台</div>
              <ProgressRail result={result} isRunning={isRunning} />
              <div className="trace-scroll">
                <div className="hypothesis-analysis-list">
                  {hypothesisAnalyses.map((hypothesis, index) => (
                    <HypothesisAnalysisCard
                      hypothesis={hypothesis}
                      defaultOpen={index === 0}
                      onDetail={setDetailView}
                      key={hypothesis.id}
                    />
                  ))}
                  {isRunning && <div className="live-indicator"><Loader2 className="spin" size={15} /> 正在等待下一步进度</div>}
                  {!result && <div className="empty">等待提交分析任务</div>}
                </div>
              </div>
            </div>
          </section>

          <section className="report-band">
            <div className="panel report-summary-panel">
              <div className="panel-title">根因报告</div>
              {result ? (
                <div className="analysis-summary-card">
                  <div className="analysis-summary-head">
                    <div className="analysis-confidence">{Math.round(result.report.confidence * 100)}%</div>
                    <div className="analysis-summary-copy">
                      <strong>{result.report.rootCause}</strong>
                      <p>{result.report.reportSummary || '报告摘要生成中。'}</p>
                    </div>
                  </div>
                  <button className="report-button" onClick={() => setDetailView(reportDetail(result))}>
                    查看完整报告
                  </button>
                </div>
              ) : (
                <div className="empty compact">报告将在分析完成后生成</div>
              )}
            </div>
          </section>

          <DetailDrawer detail={detailView} onClose={() => setDetailView(null)} />
        </>
      ) : (
        <section className="config-shell">
          <div className="panel config-toolbar">
            <div>
              <div className="panel-title">{configTitle(configView)}</div>
              <p>{configDescription(configView)}</p>
            </div>
            <button onClick={configView === 'agents' ? saveConfigs : configView === 'prompts' ? savePromptTemplates : saveKnowledgeDocuments} disabled={saving}>
              {saving ? <Loader2 className="spin" size={17} /> : <Save size={17} />}
              保存{configView === 'agents' ? '配置' : configView === 'prompts' ? 'Prompt' : '知识库'}
            </button>
          </div>
          <div className="config-mode-tabs panel">
            <button className={configView === 'agents' ? 'mode-tab active' : 'mode-tab'} onClick={() => setConfigView('agents')}>
              <Settings size={16} />
              Agent 配置
            </button>
            <button className={configView === 'prompts' ? 'mode-tab active' : 'mode-tab'} onClick={() => setConfigView('prompts')}>
              <FileSearch size={16} />
              Prompt 模板
            </button>
            <button className={configView === 'knowledge' ? 'mode-tab active' : 'mode-tab'} onClick={() => setConfigView('knowledge')}>
              <BookOpen size={16} />
              知识库
            </button>
          </div>
          {configMessage && <div className="config-message">{configMessage}</div>}
          {configView === 'agents' && (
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
          )}
          {configView === 'prompts' && (
            <PromptTemplateManager templates={promptTemplates} onChange={updatePromptTemplate} />
          )}
          {configView === 'knowledge' && (
            <KnowledgeManager
              documents={knowledgeDocuments}
              onAdd={addKnowledgeDocument}
              onChange={updateKnowledgeDocument}
              onDelete={deleteKnowledgeDocument}
            />
          )}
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
      <DebugTraceDialog
        open={showDebug}
        result={result}
        onClose={() => setShowDebug(false)}
        onDetail={setDetailView}
      />
      <AgentDebugDialog
        open={showAgentDebug}
        onClose={() => setShowAgentDebug(false)}
        onDetail={setDetailView}
      />
    </main>
  );
}

const basicKeys = new Set(['enabled', 'maxToolSteps', 'systemPrompt']);
const capabilityKeys = new Set(['tools', 'mcpServers', 'skills']);

function configTitle(view: 'agents' | 'prompts' | 'knowledge') {
  if (view === 'prompts') return 'Prompt 模板管理';
  if (view === 'knowledge') return '知识库管理';
  return 'Agent 能力配置';
}

function configDescription(view: 'agents' | 'prompts' | 'knowledge') {
  if (view === 'prompts') return '总控计划、假设评估、最终归因的提示词持久化在 MySQL，保存后下一轮模型调用生效。';
  if (view === 'knowledge') return '总控生成假设前会检索启用的知识条目，用于补充业界常见原因和排查原则。';
  return '这些配置持久化在 MySQL。总控决定查什么，领域 Agent 根据 tools、MCP、skills 自主规划怎么查。';
}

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

function PromptTemplateManager({
  templates,
  onChange
}: {
  templates: PromptTemplateItem[];
  onChange: (index: number, content: string) => void;
}) {
  const [editingAgent, setEditingAgent] = useState<string | null>(null);
  const groups = groupPromptTemplates(templates);
  const editingItems = editingAgent ? groups[editingAgent] ?? [] : [];
  return (
    <div className="prompt-template-list">
      {Object.entries(groups).map(([agentName, items]) => (
        <section className="panel prompt-agent-row" key={agentName}>
          <div className="prompt-agent-title compact">
            <span className="trace-icon">{iconFor(agentName)}</span>
            <div>
              <strong>{agentName}</strong>
              <small>{agentName === 'SupervisorAgent' ? '总控推理、计划、评估和归因模板' : '领域取证 Agent 系统提示词'}</small>
            </div>
          </div>
          <div className="prompt-agent-meta">
            <span>{items.length} 个模板</span>
            <small>{items.map(({ template }) => template.templateKey).join('、')}</small>
          </div>
          <button className="icon-button" onClick={() => setEditingAgent(agentName)}>
            <Edit3 size={16} />
            编辑
          </button>
        </section>
      ))}
      {templates.length === 0 && <div className="empty panel">暂无 Prompt 模板</div>}
      {editingAgent && (
        <div className="modal-backdrop" role="presentation" onMouseDown={() => setEditingAgent(null)}>
          <section className="agent-modal prompt-modal" role="dialog" aria-modal="true" onMouseDown={(event) => event.stopPropagation()}>
            <div className="modal-head">
              <div className="agent-name">
                <span className="trace-icon">{iconFor(editingAgent)}</span>
                <div>
                  <strong>{editingAgent}</strong>
                  <small>{editingItems.length} 个 Prompt 模板</small>
                </div>
              </div>
              <button className="close-button" onClick={() => setEditingAgent(null)} aria-label="关闭">
                <X size={18} />
              </button>
            </div>
            <div className="modal-body prompt-modal-body">
              {editingItems.map(({ template, index }) => (
                <section className="prompt-template-card" key={template.templateKey}>
                  <div className="prompt-template-head">
                    <div>
                      <strong>{template.title}</strong>
                      <small>{template.templateKey} · {template.resourcePath}</small>
                    </div>
                    <span>{template.description}</span>
                  </div>
                  <textarea
                    className="config-textarea prompt-template-editor"
                    value={template.content}
                    onChange={(event) => onChange(index, event.target.value)}
                  />
                </section>
              ))}
            </div>
            <div className="modal-actions">
              <button className="secondary-button" onClick={() => setEditingAgent(null)}>完成编辑</button>
            </div>
          </section>
        </div>
      )}
    </div>
  );
}

function groupPromptTemplates(templates: PromptTemplateItem[]) {
  return templates.reduce<Record<string, Array<{ template: PromptTemplateItem; index: number }>>>((groups, template, index) => {
    const agentName = promptAgentName(template.templateKey);
    groups[agentName] = groups[agentName] ?? [];
    groups[agentName].push({ template, index });
    return groups;
  }, {});
}

function promptAgentName(key: string) {
  if (key.startsWith('supervisor.')) return 'SupervisorAgent';
  if (key.startsWith('domain.common')) return 'DomainAgents 通用';
  const match = key.match(/^([A-Za-z0-9]+Agent)\\./);
  return match ? match[1] : '其他模板';
}

function normalizeKnowledgeDocument(document: Partial<KnowledgeDocument>): KnowledgeDocument {
  return {
    id: document.id ?? null,
    title: document.title ?? '',
    tags: document.tags ?? '',
    summary: document.summary ?? '',
    symptoms: document.symptoms ?? '',
    mechanisms: document.mechanisms ?? '',
    hypotheses: document.hypotheses ?? '',
    evidenceGaps: document.evidenceGaps ?? '',
    investigationSteps: document.investigationSteps ?? '',
    acceptanceCriteria: document.acceptanceCriteria ?? '',
    antiPatterns: document.antiPatterns ?? '',
    content: document.content ?? '',
    enabled: document.enabled ?? true
  };
}

function KnowledgeManager({
  documents,
  onAdd,
  onChange,
  onDelete
}: {
  documents: KnowledgeDocument[];
  onAdd: () => void;
  onChange: (index: number, patch: Partial<KnowledgeDocument>) => void;
  onDelete: (index: number) => void;
}) {
  const [editingIndex, setEditingIndex] = useState<number | null>(null);
  const editingDocument = editingIndex == null ? null : documents[editingIndex] ?? null;

  function addAndEdit() {
    onAdd();
    setEditingIndex(0);
  }

  function deleteAndClose(index: number) {
    onDelete(index);
    if (editingIndex === index) {
      setEditingIndex(null);
    }
  }

  return (
    <div className="knowledge-shell">
      <div className="knowledge-actions">
        <button onClick={addAndEdit}>
          <Plus size={16} />
          新增知识
        </button>
      </div>
      <div className="knowledge-list">
        {documents.map((document, index) => (
          <section className="panel knowledge-row" key={document.id ?? `new-${index}`}>
            <div className="knowledge-row-title">
              <span className="trace-icon"><BookOpen size={16} /></span>
              <div>
                <strong>{document.title || '未命名知识卡片'}</strong>
                <small>{document.tags || '未设置标签'}</small>
              </div>
            </div>
            <div className="knowledge-row-summary">
              <span>{document.enabled ? '已启用' : '已停用'} · 完整度 {knowledgeCompleteness(document)}/8</span>
              <small>{knowledgePreview(document)}</small>
            </div>
            <div className="knowledge-row-actions">
              <span className={document.enabled ? 'state-pill on' : 'state-pill off'}>
                {document.enabled ? '启用' : '停用'}
              </span>
              <button className="icon-button" onClick={() => setEditingIndex(index)}>
                <Edit3 size={16} />
                编辑
              </button>
            </div>
          </section>
        ))}
        {documents.length === 0 && <div className="empty panel">暂无知识条目</div>}
      </div>
      {editingDocument && editingIndex != null && (
        <div className="modal-backdrop" role="presentation" onMouseDown={() => setEditingIndex(null)}>
          <section className="agent-modal knowledge-modal" role="dialog" aria-modal="true" onMouseDown={(event) => event.stopPropagation()}>
            <div className="modal-head">
              <div className="agent-name">
                <span className="trace-icon"><BookOpen size={16} /></span>
                <div>
                  <strong>{editingDocument.title || '未命名知识卡片'}</strong>
                  <small>LLM Wiki 诊断卡片</small>
                </div>
              </div>
              <button className="close-button" onClick={() => setEditingIndex(null)} aria-label="关闭">
                <X size={18} />
              </button>
            </div>
            <div className="modal-body knowledge-modal-body">
              <div className="knowledge-head-actions">
                <label className="knowledge-toggle">
                  <input
                    type="checkbox"
                    checked={editingDocument.enabled}
                    onChange={(event) => onChange(editingIndex, { enabled: event.target.checked })}
                  />
                  启用这张知识卡
                </label>
                <button className="icon-button danger" onClick={() => deleteAndClose(editingIndex)}>
                  <Trash2 size={16} />
                  删除
                </button>
              </div>
              <div className="config-fields">
                <label className="config-field">
                  <span>标题</span>
                  <small>用于列表识别和知识检索展示</small>
                  <input value={editingDocument.title} onChange={(event) => onChange(editingIndex, { title: event.target.value })} />
                </label>
                <label className="config-field">
                  <span>标签</span>
                  <small>逗号分隔，例如 java,druid,连接池</small>
                  <input value={editingDocument.tags ?? ''} onChange={(event) => onChange(editingIndex, { tags: event.target.value })} />
                </label>
              </div>
              <div className="knowledge-wiki-grid">
                <KnowledgeTextarea
                  title="摘要"
                  hint="一句话说明这张卡解决哪类故障"
                  value={editingDocument.summary}
                  onChange={(value) => onChange(editingIndex, { summary: value })}
                />
                <KnowledgeTextarea
                  title="典型现象"
                  hint="用户输入、日志、指标里会出现什么信号"
                  value={editingDocument.symptoms}
                  onChange={(value) => onChange(editingIndex, { symptoms: value })}
                />
                <KnowledgeTextarea
                  title="机制说明"
                  hint="解释现象为什么会发生，但不要直接写最终根因"
                  value={editingDocument.mechanisms}
                  onChange={(value) => onChange(editingIndex, { mechanisms: value })}
                />
                <KnowledgeTextarea
                  title="常见候选假设"
                  hint="给总控参考的原子根因方向，一行一个"
                  value={editingDocument.hypotheses}
                  onChange={(value) => onChange(editingIndex, { hypotheses: value })}
                />
                <KnowledgeTextarea
                  title="证据缺口"
                  hint="每个假设需要闭合哪些事实"
                  value={editingDocument.evidenceGaps}
                  onChange={(value) => onChange(editingIndex, { evidenceGaps: value })}
                />
                <KnowledgeTextarea
                  title="取证步骤"
                  hint="建议总控如何调度 CodeAgent、LogAgent、DatabaseAgent 等"
                  value={editingDocument.investigationSteps}
                  onChange={(value) => onChange(editingIndex, { investigationSteps: value })}
                />
                <KnowledgeTextarea
                  title="判定标准"
                  hint="什么事实才能支持或反驳假设，区分现象证据和根因证据"
                  value={editingDocument.acceptanceCriteria}
                  onChange={(value) => onChange(editingIndex, { acceptanceCriteria: value })}
                />
                <KnowledgeTextarea
                  title="反模式"
                  hint="提醒总控不要做哪些草率判断"
                  value={editingDocument.antiPatterns}
                  onChange={(value) => onChange(editingIndex, { antiPatterns: value })}
                />
              </div>
              <KnowledgeTextarea
                title="补充说明"
                hint="兼容旧知识内容，可放参考资料、案例说明或长文本"
                value={editingDocument.content}
                onChange={(value) => onChange(editingIndex, { content: value })}
                wide
              />
            </div>
            <div className="modal-actions">
              <button className="secondary-button" onClick={() => setEditingIndex(null)}>完成编辑</button>
            </div>
          </section>
        </div>
      )}
    </div>
  );
}

function knowledgeCompleteness(document: KnowledgeDocument) {
  return [
    document.summary,
    document.symptoms,
    document.mechanisms,
    document.hypotheses,
    document.evidenceGaps,
    document.investigationSteps,
    document.acceptanceCriteria,
    document.antiPatterns
  ].filter((value) => (value ?? '').trim().length > 0).length;
}

function knowledgePreview(document: KnowledgeDocument) {
  return [document.summary, document.symptoms, document.hypotheses, document.content]
    .find((value) => (value ?? '').trim().length > 0)
    ?.replace(/\s+/g, ' ')
    .trim() || '暂无摘要';
}

function KnowledgeTextarea({
  title,
  hint,
  value,
  onChange,
  wide
}: {
  title: string;
  hint: string;
  value: string;
  onChange: (value: string) => void;
  wide?: boolean;
}) {
  return (
    <label className={wide ? 'config-field knowledge-field wide' : 'config-field knowledge-field'}>
      <span>{title}</span>
      <small>{hint}</small>
      <textarea
        className="config-textarea knowledge-editor"
        value={value ?? ''}
        onChange={(event) => onChange(event.target.value)}
      />
    </label>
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

function ProgressRail({ result, isRunning }: { result: AnalysisResult | null; isRunning: boolean }) {
  const hypothesisCount = result
    ? new Set(result.evidence.flatMap((item) => boundHypothesisIds(item))).size
    : 0;
  const stages = [
    { label: '输入解析', done: Boolean(result) },
    { label: '生成假设', done: Boolean(result?.agentRuns.some((run) => (run.hypotheses?.length ?? 0) > 0)) },
    { label: '按假设论证', done: hypothesisCount > 0 || isRunning },
    { label: '最终归因', done: Boolean(result?.report.rootCause) }
  ];
  return (
    <div className="progress-rail" aria-label="分析进度">
      {stages.map((stage, index) => (
        <div className={stage.done ? 'progress-step done' : 'progress-step'} key={stage.label}>
          <span>{index + 1}</span>
          <strong>{stage.label}</strong>
        </div>
      ))}
    </div>
  );
}

function HypothesisAnalysisCard({
  hypothesis,
  defaultOpen,
  onDetail
}: {
  hypothesis: HypothesisAnalysis;
  defaultOpen: boolean;
  onDetail: (detail: DetailView) => void;
}) {
  return (
    <details className={`hypothesis-analysis-card ${hypothesisStatusClass(hypothesis.status)}`} open={defaultOpen}>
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
            </div>
            <div className="round-grid">
              <div className="section-label">总控下达的取证命令</div>
              <div className="section-label">取证结果</div>
              {roundPairRows(round).map(({ task, evidence }, index) => (
                <React.Fragment key={`${hypothesis.id}-${round.index}-${index}`}>
                  {task ? (
                  <button
                    className="round-task action-card"
                    key={`${task.targetAgent}-${task.objective}-${index}`}
                    onClick={() => onDetail(taskDetail(task, hypothesis.id, round.index))}
                    type="button"
                  >
                    <div className="task-heading">
                      <strong>{task.targetAgent}</strong>
                      <span>{taskKindLabel(task.taskKind)}</span>
                    </div>
                    <p>{task.objective}</p>
                    <small>点击查看查询、评判标准和证据缺口</small>
                  </button>
                  ) : (
                    <div className="round-empty-card">本轮没有新增取证命令。</div>
                  )}
                  {evidence ? (
                  <button
                    className="evidence-chain-item action-card"
                    key={`${evidence.id}-${index}`}
                    onClick={() => onDetail(evidenceDetail(evidence))}
                    type="button"
                  >
                    <div className="evidence-header">
                      <strong>{evidence.sourceAgent}</strong>
                      <span className={stanceClass(evidence)}>{evidence.stance || 'NEUTRAL'}</span>
                    </div>
                    <p className="evidence-summary">{evidenceResult(evidence)}</p>
                    <small>点击查看工具调用与原始命中</small>
                  </button>
                  ) : (
                    <div className="round-empty-card">当前命令暂无关联取证结果。</div>
                  )}
                </React.Fragment>
              ))}
            </div>
            <button
              className="round-evaluation action-card"
              onClick={() => round.evaluation && onDetail(evaluationDetail(round.evaluation, hypothesis.id, round.index))}
              type="button"
            >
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
            </button>
          </section>
        )) : (
          <div className="empty-evidence">当前假设还没有进入论证轮次。</div>
        )}
      </div>
    </details>
  );
}

function hypothesisStatusClass(status: string) {
  if (status === '论证中') {
    return 'hypothesis-analysis-card--active';
  }
  if (status === '已支持') {
    return 'hypothesis-analysis-card--supported';
  }
  if (status === '已反驳') {
    return 'hypothesis-analysis-card--refuted';
  }
  if (status.includes('证据不足') || status.includes('能力不足')) {
    return 'hypothesis-analysis-card--insufficient';
  }
  return 'hypothesis-analysis-card--pending';
}

function DetailDrawer({ detail, onClose }: { detail: DetailView | null; onClose: () => void }) {
  if (!detail) {
    return null;
  }
  return (
    <aside className="detail-drawer" role="dialog" aria-modal="false">
      <div className="drawer-head">
        <div>
          <strong>{detail.title}</strong>
          <small>{detail.subtitle}</small>
        </div>
        <button className="close-button" onClick={onClose} aria-label="关闭">
          <X size={18} />
        </button>
      </div>
      {detail.badge && <div className="drawer-badge">{detail.badge}</div>}
      <div className="drawer-body">
        {detail.sections.map((section, index) => (
          <section className="drawer-section" key={`${section.title}-${index}`}>
            <div className="section-label">{section.title}</div>
            {section.body && <p>{section.body}</p>}
            {section.items && (
              <ul>
                {section.items.map((item, itemIndex) => <li key={`${item}-${itemIndex}`}>{item}</li>)}
              </ul>
            )}
            {section.code && <pre className="detail-pre">{section.code}</pre>}
          </section>
        ))}
      </div>
    </aside>
  );
}

function DebugTraceDialog({
  open,
  result,
  onClose,
  onDetail
}: {
  open: boolean;
  result: AnalysisResult | null;
  onClose: () => void;
  onDetail: (detail: DetailView) => void;
}) {
  const [debugView, setDebugView] = useState<'agent' | 'model'>('agent');
  if (!open) {
    return null;
  }
  const allTraces = result?.debugTraces ?? [];
  const agentTraces = allTraces.filter((trace) => !trace.phase.startsWith('LLM_'));
  const modelTraces = allTraces.filter((trace) => trace.phase.startsWith('LLM_'));
  const traces = debugView === 'agent' ? agentTraces : modelTraces;
  const emptyText = debugView === 'agent' ? '等待 Agent 执行记录。' : '等待大模型调用记录。';
  return (
    <div className="modal-backdrop debug-backdrop" role="presentation" onMouseDown={onClose}>
      <section className="debug-dialog" role="dialog" aria-modal="true" onMouseDown={(event) => event.stopPropagation()}>
        <div className="debug-dialog-head">
          <div>
            <strong>Debug 控制面板</strong>
            <small>分别查看 Agent 执行输入输出和大模型 system/user prompt 与原始响应</small>
          </div>
          <div className="debug-dialog-actions">
            <span>{debugView === 'agent' ? agentTraces.length : modelTraces.length} 条记录</span>
            <button className="close-button" onClick={onClose} aria-label="关闭 Debug 控制面板">
              <X size={18} />
            </button>
          </div>
        </div>
        <div className="debug-tabs" role="tablist" aria-label="Debug 视角">
          <button
            className={debugView === 'agent' ? 'debug-tab active' : 'debug-tab'}
            onClick={() => setDebugView('agent')}
            role="tab"
            aria-selected={debugView === 'agent'}
            type="button"
          >
            Agent 视角
            <small>{agentTraces.length}</small>
          </button>
          <button
            className={debugView === 'model' ? 'debug-tab active' : 'debug-tab'}
            onClick={() => setDebugView('model')}
            role="tab"
            aria-selected={debugView === 'model'}
            type="button"
          >
            模型视角
            <small>{modelTraces.length}</small>
          </button>
        </div>
        {traces.length > 0 ? (
          <div className="debug-table" role="table" aria-label="Debug traces">
            <div className="debug-row debug-head" role="row">
              <span>阶段</span>
              <span>Agent</span>
              <span>动作</span>
              <span>输入</span>
              <span>输出</span>
              <span>耗时</span>
            </div>
            {traces.map((trace, index) => (
              <button
                className="debug-row"
                key={trace.id}
                onClick={() => {
                  onDetail(debugTraceDetail(trace, index + 1));
                }}
                type="button"
              >
                <span>{phaseLabel(trace.phase)}</span>
                <strong>{trace.agentName}</strong>
                <em>{trace.action}</em>
                <p>{trace.inputPreview || '无输入记录'}</p>
                <p>{trace.outputPreview || '无输出记录'}</p>
                <small>{trace.elapsedMs}ms</small>
              </button>
            ))}
          </div>
        ) : (
          <div className="empty compact">{emptyText}</div>
        )}
      </section>
    </div>
  );
}

const debugAgents = ['CodeAgent', 'LogAgent', 'DatabaseAgent', 'RedisAgent', 'JvmOomAgent', 'KnowledgeAgent'];
const debugTaskKinds = ['VERIFICATION', 'QUERY', 'JUDGEMENT', 'STATISTICS'];

function AgentDebugDialog({
  open,
  onClose,
  onDetail
}: {
  open: boolean;
  onClose: () => void;
  onDetail: (detail: DetailView) => void;
}) {
  const [form, setForm] = useState({
    targetAgent: 'CodeAgent',
    taskKind: 'VERIFICATION',
    objective: '检查 OrderService.java 中 resetDemoData 方法的数据库连接获取与释放逻辑，确认是否存在连接未关闭的代码路径。',
    queries: 'OrderService.java\nresetDemoData\ngetConnection\nclose\nfinally\ntry-with-resources',
    expectedSignals: 'connection_not_released',
    hypothesisIds: 'H_DEBUG',
    evidenceGaps: 'OrderService.resetDemoData 是否存在连接未释放的代码路径',
    acceptanceCriteria: '若发现任意一条执行路径未调用 close() 或等效释放方法，则支持 H_DEBUG；若所有路径均显式释放，则可排除',
    input: ''
  });
  const [running, setRunning] = useState(false);
  const [error, setError] = useState('');
  const [result, setResult] = useState<AgentDebugResult | null>(null);

  if (!open) {
    return null;
  }

  const update = (key: keyof typeof form, value: string) => {
    setForm((current) => ({ ...current, [key]: value }));
  };

  const runDebug = async () => {
    setRunning(true);
    setError('');
    try {
      const request: AgentDebugRequest = {
        targetAgent: form.targetAgent,
        taskKind: form.taskKind,
        objective: form.objective,
        queries: linesOf(form.queries),
        expectedSignals: linesOf(form.expectedSignals),
        hypothesisIds: linesOf(form.hypothesisIds),
        evidenceGaps: linesOf(form.evidenceGaps),
        acceptanceCriteria: linesOf(form.acceptanceCriteria),
        input: form.input
      };
      const response = await fetch('/api/agent-debug/run', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(request)
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      setResult(await response.json());
    } catch (err) {
      setError(err instanceof Error ? `子 Agent 调试失败：${err.message}` : '子 Agent 调试失败');
    } finally {
      setRunning(false);
    }
  };

  return (
    <div className="modal-backdrop debug-backdrop" role="presentation" onMouseDown={onClose}>
      <section className="agent-debug-dialog" role="dialog" aria-modal="true" onMouseDown={(event) => event.stopPropagation()}>
        <div className="debug-dialog-head">
          <div>
            <strong>子 Agent 调试台</strong>
            <small>模拟 Supervisor 下达单个取证任务，只运行选中的子 Agent</small>
          </div>
          <div className="debug-dialog-actions">
            <button className="close-button" onClick={onClose} aria-label="关闭子 Agent 调试台">
              <X size={18} />
            </button>
          </div>
        </div>
        <div className="agent-debug-grid">
          <div className="agent-debug-form">
            <label className="config-field">
              <span>目标 Agent</span>
              <select value={form.targetAgent} onChange={(event) => update('targetAgent', event.target.value)}>
                {debugAgents.map((agent) => <option value={agent} key={agent}>{agent}</option>)}
              </select>
            </label>
            <label className="config-field">
              <span>任务类型</span>
              <select value={form.taskKind} onChange={(event) => update('taskKind', event.target.value)}>
                {debugTaskKinds.map((kind) => <option value={kind} key={kind}>{taskKindLabel(kind)}</option>)}
              </select>
            </label>
            <DebugTextarea label="论证目标" value={form.objective} onChange={(value) => update('objective', value)} rows={4} />
            <DebugTextarea label="检索线索（一行一个）" value={form.queries} onChange={(value) => update('queries', value)} />
            <DebugTextarea label="期待信号（一行一个）" value={form.expectedSignals} onChange={(value) => update('expectedSignals', value)} />
            <DebugTextarea label="绑定假设（一行一个）" value={form.hypothesisIds} onChange={(value) => update('hypothesisIds', value)} />
            <DebugTextarea label="证据缺口（一行一个）" value={form.evidenceGaps} onChange={(value) => update('evidenceGaps', value)} />
            <DebugTextarea label="评判标准（一行一个）" value={form.acceptanceCriteria} onChange={(value) => update('acceptanceCriteria', value)} />
            <DebugTextarea label="可选背景输入" value={form.input} onChange={(value) => update('input', value)} rows={3} />
            <button onClick={runDebug} disabled={running || !form.objective.trim()}>
              {running ? <Loader2 className="spin" size={17} /> : <Send size={17} />}
              运行子 Agent
            </button>
            {error && <div className="error">{error}</div>}
          </div>
          <div className="agent-debug-result">
            <div className="section-label">调试结果</div>
            {result ? (
              <>
                <div className="debug-result-card">
                  <strong>AgentOutput</strong>
                  <p>{result.summary || '未返回 AgentOutput.summary'}</p>
                </div>
                {result.evidence.length > 0 ? result.evidence.map((item) => (
                  <button
                    className="evidence-chain-item action-card"
                    onClick={() => onDetail(evidenceDetail(item))}
                    type="button"
                    key={item.id}
                  >
                    <div className="evidence-header">
                      <strong>{item.sourceAgent}</strong>
                      <span className={stanceClass(item)}>{item.stance || 'NEUTRAL'}</span>
                    </div>
                    <p className="evidence-summary">{evidenceResult(item)}</p>
                    <small>点击查看工具调用与原始命中</small>
                  </button>
                )) : <div className="empty compact">没有返回 EvidenceItem</div>}
                <div className="section-label">AgentScope 输入输出</div>
                {agentScopeDebugTraces(result.debugTraces).length > 0 ? agentScopeDebugTraces(result.debugTraces).map((trace, index) => (
                  <button
                    className="debug-mini-row"
                    onClick={() => onDetail(debugTraceDetail(trace, index + 1))}
                    type="button"
                    key={trace.id}
                  >
                    <strong>{phaseLabel(trace.phase)}</strong>
                    <span>{trace.agentName}</span>
                    <p>{trace.outputPreview || trace.inputPreview || '无摘要'}</p>
                  </button>
                )) : <div className="empty compact">没有 AgentScope 输入输出记录</div>}
              </>
            ) : (
              <div className="empty compact">填写模拟总控任务后运行，结果会显示在这里。</div>
            )}
          </div>
        </div>
      </section>
    </div>
  );
}

function DebugTextarea({
  label,
  value,
  onChange,
  rows = 2
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  rows?: number;
}) {
  return (
    <label className="config-field">
      <span>{label}</span>
      <textarea value={value} onChange={(event) => onChange(event.target.value)} rows={rows} />
    </label>
  );
}

function linesOf(value: string) {
  return value
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);
}

function agentScopeDebugTraces(traces: DebugTraceEvent[]) {
  return traces.filter((trace) => trace.phase === 'AGENT_DEBUG');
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

function evidenceDetailText(item: EvidenceItem) {
  const parts = [
    item.excerpt ? `工具调用与原始返回：\n${item.excerpt}` : '',
    item.signals.length > 0 ? `\n\n系统提取信号：\n${item.signals.join(', ')}` : ''
  ].filter(Boolean);
  return parts.join('');
}

function taskDetail(task: ToolTask, hypothesisId: string, roundIndex: number): DetailView {
  return {
    title: `${hypothesisId} 第 ${roundIndex} 轮取证命令`,
    subtitle: `${task.targetAgent} · ${taskKindLabel(task.taskKind)}`,
    badge: hypothesisList(task.hypothesisIds),
    sections: [
      { title: '论证目标', body: task.objective },
      { title: '查询指令', items: task.queries.length > 0 ? task.queries : ['未提供查询指令'] },
      { title: '评判标准', items: task.acceptanceCriteria?.length ? task.acceptanceCriteria : ['未提供评判标准'] },
      { title: '待补证据缺口', items: task.evidenceGaps?.length ? task.evidenceGaps : ['未声明证据缺口'] }
    ]
  };
}

function evidenceDetail(item: EvidenceItem): DetailView {
  return {
    title: `${item.sourceAgent} 取证结果`,
    subtitle: `${item.sourceTool} · ${hypothesisLabel(item)}`,
    badge: `${stanceLabel(item.stance)} · ${Math.round(item.confidence * 100)}%`,
    sections: [
      { title: '子 Agent 回复总控', body: item.summary || '未返回取证结果' },
      { title: '工具调用与原始命中', code: evidenceDetailText(item) || '该取证结果没有返回工具详情。' }
    ]
  };
}

function evaluationDetail(evaluation: HypothesisEvaluationView, hypothesisId: string, roundIndex: number): DetailView {
  return {
    title: `${hypothesisId} 第 ${roundIndex} 轮阶段性判断`,
    subtitle: `${evaluation.status} · ${Math.round(evaluation.confidence * 100)}%`,
    badge: evaluation.nextTasks.length > 0 ? `追加 ${evaluation.nextTasks.length} 个命令` : '未追加取证',
    sections: [
      { title: '判断说明', body: evaluation.reasoningNote || '未记录判断说明' },
      {
        title: '下一步命令',
        items: evaluation.nextTasks.length > 0
          ? evaluation.nextTasks.map((task) => `${task.targetAgent}：${task.objective}`)
          : ['总控没有追加下一步命令']
      }
    ]
  };
}

function reportDetail(result: AnalysisResult): DetailView {
  return {
    title: '根因分析报告',
    subtitle: `置信度 ${Math.round(result.report.confidence * 100)}%`,
    sections: [
      { title: '最可能根因', body: result.report.rootCause || '未生成根因' },
      { title: '推理摘要', body: result.report.reportSummary || '未生成推理摘要' },
      { title: '关键证据链', items: result.report.evidenceChain.length > 0 ? result.report.evidenceChain : ['报告未返回证据链'] },
      { title: '修复建议', items: result.report.repairSuggestions.length > 0 ? result.report.repairSuggestions : ['报告未返回修复建议'] }
    ]
  };
}

function debugTraceDetail(trace: DebugTraceEvent, index: number): DetailView {
  const isModelTrace = trace.phase.startsWith('LLM_');
  return {
    title: `${isModelTrace ? '模型调用' : 'Agent 执行'} #${index} ${phaseLabel(trace.phase)}`,
    subtitle: `${trace.agentName} · ${trace.action}`,
    badge: `${trace.status} · ${trace.elapsedMs}ms`,
    sections: [
      { title: '阶段', body: trace.phase },
      { title: '输入摘要', body: trace.inputPreview || '无输入摘要' },
      { title: '输出摘要', body: trace.outputPreview || '无输出摘要' },
      { title: isModelTrace ? '完整 Prompt' : '完整输入', code: trace.fullInput || '无完整输入记录' },
      { title: isModelTrace ? '原始模型响应' : '完整输出', code: trace.fullOutput || '无完整输出记录' },
      ...(trace.error ? [{ title: '错误信息', code: trace.error }] : [])
    ]
  };
}

function phaseLabel(phase: string) {
  if (phase === 'INPUT_PARSE') return '输入解析';
  if (phase === 'PLAN') return '总控计划';
  if (phase === 'KNOWLEDGE_ROUTE') return '知识路由';
  if (phase === 'LLM_KNOWLEDGE_ROUTING') return '知识路由';
  if (phase === 'LLM_PLAN') return '总控计划';
  if (phase === 'LLM_DIAGNOSIS') return '最终归因';
  if (phase === 'LLM_TOOL_AGENT') return '子 Agent';
  if (phase === 'LLM_REPORT') return '报告生成';
  if (phase === 'HYPOTHESIS_EVALUATION') return '假设评判';
  if (phase === 'DIAGNOSIS') return '最终归因';
  if (phase === 'REPORT') return '报告生成';
  if (phase.startsWith('TOOL_AGENT_INITIAL')) return '初始取证';
  if (phase.startsWith('TOOL_AGENT_FOLLOWUP')) return '追加取证';
  return phase;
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
  result.evidence.forEach((item) => {
    boundHypothesisIds(item).forEach((id) => {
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

function stanceLabel(value?: string) {
  switch ((value ?? 'NEUTRAL').toUpperCase()) {
    case 'SUPPORTS':
      return '支持';
    case 'REFUTES':
      return '反驳';
    case 'INSUFFICIENT':
      return '证据不足';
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
      evidenceChain: group.items,
      rounds: []
    });
  });

  const evidenceByHypothesis = new Map<string, EvidenceItem[]>();
  result.evidence.forEach((item) => {
    boundHypothesisIds(item).forEach((id) => {
      evidenceByHypothesis.set(id, [...(evidenceByHypothesis.get(id) ?? []), item]);
    });
  });

  const initialTasksByHypothesis = new Map<string, ToolTask[]>();
  result.agentRuns
    .filter((run) => run.agentName.includes('Supervisor'))
    .filter((run) => run.summary.includes('第一轮取证计划') || run.summary.includes('总控模型原始规划'))
    .flatMap((run) => run.tasks ?? [])
    .forEach((task) => {
      boundTaskHypothesisIds(task).forEach((id) => {
        initialTasksByHypothesis.set(id, initialTasksByHypothesis.get(id) ?? []);
        initialTasksByHypothesis.get(id)!.push(task);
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
        round.commands.push(...uniqueTasks(initialTasksByHypothesis.get(startId) ?? []));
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
    }
  }

  analyses.forEach((analysis, id) => {
    const evidence = evidenceByHypothesis.get(id) ?? analysis.evidenceChain;
    analysis.evidenceChain = evidence;
    analysis.evidenceCount = evidence.length;
    analysis.rounds.forEach((round) => {
      round.evidence = evidenceForCommands(evidence, round.commands);
    });
  });

  return Array.from(analyses.values())
    .sort((left, right) => compareHypothesisId(left.id, right.id));
}

function evidenceForCommands(evidence: EvidenceItem[], commands: ToolTask[]) {
  if (commands.length === 0) {
    return [];
  }
  const matched = evidence.filter((item) => commands.some((task) => evidenceMatchesCommand(item, task)));
  return dedupeEvidence(matched);
}

function roundPairRows(round: HypothesisRound) {
  const rowCount = Math.max(round.commands.length, round.evidence.length, 1);
  return Array.from({ length: rowCount }, (_, index) => ({
    task: round.commands[index] ?? null,
    evidence: round.evidence[index] ?? null
  }));
}

function evidenceMatchesCommand(item: EvidenceItem, task: ToolTask) {
  if (item.sourceAgent !== task.targetAgent) {
    return false;
  }
  const evidenceTaskText = normalizeMatchText(item.task || item.summary);
  const objectiveText = normalizeMatchText(task.objective);
  if (evidenceTaskText && objectiveText && (evidenceTaskText.includes(objectiveText) || objectiveText.includes(evidenceTaskText))) {
    return true;
  }
  const queryText = normalizeMatchText(task.queries.join(' '));
  return Boolean(queryText && evidenceTaskText && queryText.split(' ').some((token) => token.length >= 4 && evidenceTaskText.includes(token)));
}

function dedupeEvidence(items: EvidenceItem[]) {
  const seen = new Set<string>();
  return items.filter((item) => {
    const key = item.id || `${item.sourceAgent}|${item.task}|${item.summary}`;
    if (seen.has(key)) {
      return false;
    }
    seen.add(key);
    return true;
  });
}

function normalizeMatchText(value: string) {
  return value
    .toLowerCase()
    .replace(/[^\p{L}\p{N}_.$:/-]+/gu, ' ')
    .replace(/\s+/g, ' ')
    .trim();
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
    evidence: [...analysis.evidenceChain],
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

function boundHypothesisIds(item: EvidenceItem) {
  return (item.hypothesisIds ?? []).filter(isRealHypothesisId);
}

function boundTaskHypothesisIds(task: ToolTask) {
  return (task.hypothesisIds ?? []).filter(isRealHypothesisId);
}

function isRealHypothesisId(id: string) {
  return /^H\d+$/.test(id);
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
