import React, { useState } from 'react';
import { createRoot } from 'react-dom/client';
import { Activity, Database, FileSearch, GitBranch, Loader2, Send, Server, ShieldCheck } from 'lucide-react';
import './styles.css';

type EvidenceItem = {
  id: string;
  sourceAgent: string;
  sourceTool: string;
  type: string;
  summary: string;
  excerpt: string;
  signals: string[];
  confidence: number;
};

type AgentRun = {
  agentName: string;
  status: string;
  summary: string;
};

type AnalysisResult = {
  task: { id: string; status: string };
  report: {
    rootCause: string;
    confidence: number;
    evidenceChain: string[];
    repairSuggestions: string[];
  };
  evidence: EvidenceItem[];
  agentRuns: AgentRun[];
};

const sample = `2026-05-03 10:21:43 ERROR demo-service java.lang.OutOfMemoryError: Java heap space
at com.example.export.ExportService.exportAll(ExportService.java:88)
traceId=abc-123`;

const iconFor = (agent: string) => {
  if (agent.includes('Log')) return <Activity size={16} />;
  if (agent.includes('Database')) return <Database size={16} />;
  if (agent.includes('Code')) return <GitBranch size={16} />;
  if (agent.includes('Redis')) return <Server size={16} />;
  if (agent.includes('Jvm')) return <FileSearch size={16} />;
  return <ShieldCheck size={16} />;
};

function App() {
  const [input, setInput] = useState(sample);
  const [result, setResult] = useState<AnalysisResult | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  async function submit() {
    setLoading(true);
    setError('');
    try {
      const response = await fetch('/api/analysis-tasks', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ input })
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      setResult(await response.json());
    } catch (err) {
      setError(err instanceof Error ? err.message : '提交失败');
    } finally {
      setLoading(false);
    }
  }

  return (
    <main className="app-shell">
      <section className="topbar">
        <div>
          <h1>FaultScope AI</h1>
          <p>Supervisor Agent 跨域推理，工具 Agent 只负责真实取证。</p>
        </div>
        <div className="status-pill">{result?.task.status ?? 'READY'}</div>
      </section>

      <section className="workspace">
        <div className="panel input-panel">
          <div className="panel-title">异常输入</div>
          <textarea value={input} onChange={(event) => setInput(event.target.value)} />
          <button onClick={submit} disabled={loading || input.trim().length === 0}>
            {loading ? <Loader2 className="spin" size={17} /> : <Send size={17} />}
            开始分析
          </button>
          {error && <div className="error">{error}</div>}
        </div>

        <div className="panel trace-panel">
          <div className="panel-title">智能体轨迹</div>
          <div className="trace-list">
            {(result?.agentRuns ?? []).map((run, index) => (
              <div className="trace-item" key={`${run.agentName}-${index}`}>
                <span className="trace-icon">{iconFor(run.agentName)}</span>
                <div>
                  <strong>{run.agentName}</strong>
                  <p>{run.summary}</p>
                </div>
              </div>
            ))}
            {!result && <div className="empty">等待提交分析任务</div>}
          </div>
        </div>

        <div className="panel report-panel">
          <div className="panel-title">根因报告</div>
          {result ? (
            <>
              <div className="confidence">{Math.round(result.report.confidence * 100)}%</div>
              <h2>{result.report.rootCause}</h2>
              <div className="section-label">修复建议</div>
              <ul>
                {result.report.repairSuggestions.map((item) => <li key={item}>{item}</li>)}
              </ul>
            </>
          ) : (
            <div className="empty">报告将在分析完成后生成</div>
          )}
        </div>
      </section>

      <section className="evidence-band">
        <div className="panel evidence-panel">
          <div className="panel-title">证据板</div>
          <div className="evidence-grid">
            {(result?.evidence ?? []).map((item) => (
              <article className="evidence-card" key={item.id}>
                <div className="evidence-head">
                  <span>{item.sourceAgent}</span>
                  <strong>{Math.round(item.confidence * 100)}%</strong>
                </div>
                <h3>{item.summary}</h3>
                <p>{item.excerpt}</p>
                <div className="signals">
                  {item.signals.map((signal) => <span key={signal}>{signal}</span>)}
                </div>
              </article>
            ))}
          </div>
        </div>
      </section>
    </main>
  );
}

createRoot(document.getElementById('root')!).render(<App />);
