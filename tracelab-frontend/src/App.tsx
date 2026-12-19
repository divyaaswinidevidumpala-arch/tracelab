import { useCallback, useEffect, useRef, useState } from 'react'
import Editor from '@monaco-editor/react'
import type { editor as MonacoEditor } from 'monaco-editor'
import {
  Archive,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  Circle,
  Clock3,
  FileCode2,
  Folder,
  MoreHorizontal,
  PanelLeft,
  Pause,
  Play,
  Plus,
  RotateCcw,
  Settings,
  SkipForward,
  Terminal,
  Trash2,
  UserRound,
} from 'lucide-react'
import AuthScreen from './AuthScreen'
import {
  AUTH_TOKEN_KEY,
  executionApi,
  projectApi,
  type AuthUser,
  type Project,
  type TraceEvent,
} from './api'
import { getCurrentSourceLine, getReplayState, parseStackFrame } from './replayState.mjs'
import './App.css'

const initialCode = `public class Main {
    public static void main(String[] args) {
        int limit = 5;
        int sum = 0;

        for (int i = 1; i <= limit; i++) {
            sum += i;
            System.out.println("Sum: " + sum);
        }

        System.out.println("Done!");
    }
}`

const historyRuns: Array<{
  id: string
  executionId: number
  name: string
  time: string
  status: string
}> = []

function formatExecutionTime(value: string) {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return 'Unknown time'
  const elapsedSeconds = Math.floor((Date.now() - date.getTime()) / 1000)
  if (elapsedSeconds < 60) return 'Just now'
  if (elapsedSeconds < 3600) return `${Math.floor(elapsedSeconds / 60)} min ago`
  if (elapsedSeconds < 86400) return `${Math.floor(elapsedSeconds / 3600)} hr ago`
  return date.toLocaleDateString()
}

type WorkspaceProps = {
  userEmail: string
  onLogout: () => void
}

function Workspace({ userEmail, onLogout }: WorkspaceProps) {
  const [code, setCode] = useState(initialCode)
  const [step, setStep] = useState(0)
  const [isRunning, setIsRunning] = useState(false)
  const [status, setStatus] = useState('Ready')
  const [consoleOpen, setConsoleOpen] = useState(true)
  const [activeTab, setActiveTab] = useState<'variables' | 'stack'>('variables')
  const [history, setHistory] = useState(historyRuns)
  const [output, setOutput] = useState<string[]>([])
  const [traceEvents, setTraceEvents] = useState<TraceEvent[]>([])
  const [isPlaying, setIsPlaying] = useState(false)
  const [projects, setProjects] = useState<Project[]>([])
  const [projectManagerOpen, setProjectManagerOpen] = useState(false)
  const [projectName, setProjectName] = useState('')
  const [projectDescription, setProjectDescription] = useState('')
  const [editingProjectId, setEditingProjectId] = useState<number | null>(null)
  const [projectError, setProjectError] = useState('')
  const [projectLoading, setProjectLoading] = useState(true)
  const [editorReady, setEditorReady] = useState(false)
  const editorRef = useRef<MonacoEditor.IStandaloneCodeEditor | null>(null)
  const decorationsRef = useRef<MonacoEditor.IEditorDecorationsCollection | null>(null)
  const replayRequestId = useRef(0)

  const currentTraceEvent = traceEvents[step]
  const currentSourceLine = getCurrentSourceLine(traceEvents, step)
  const currentStep = {
    event: currentTraceEvent?.eventType.replaceAll('_', ' ').toLowerCase() ?? 'No trace available',
  }

  const loadExecutions = useCallback(async () => {
    try {
      const response = await executionApi.getAll()
      setHistory(response.data.map((execution) => ({
        id: `TL-${execution.id}`,
        executionId: execution.id,
        name: 'Main.java',
        time: formatExecutionTime(execution.startedAt),
        status: execution.status === 'SUCCESS' ? 'Success' : 'Error',
      })))
    } catch {
      setProjectError('Unable to load execution history.')
    }
  }, [])

  const loadProjects = useCallback(async () => {
    try {
      const response = await projectApi.getAll()
      setProjects(response.data)
    } catch {
      setProjectError('Unable to load projects.')
    } finally {
      setProjectLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!editorRef.current || !editorReady) return
    decorationsRef.current?.clear()
    if (currentSourceLine === null) return
    decorationsRef.current = editorRef.current.createDecorationsCollection([
      {
        range: {
          startLineNumber: currentSourceLine,
          startColumn: 1,
          endLineNumber: currentSourceLine,
          endColumn: 1,
        },
        options: {
          isWholeLine: true,
          className: 'trace-current-line',
          glyphMarginClassName: 'trace-current-glyph',
        },
      },
    ])
  }, [currentSourceLine, editorReady])

  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect -- updates follow the async API response
    void loadProjects()
    void loadExecutions()
  }, [loadExecutions, loadProjects])

  const replayState = getReplayState(traceEvents, step)

  useEffect(() => {
    if (!isPlaying || traceEvents.length === 0) return
    if (step >= traceEvents.length - 1) return
    const timer = window.setTimeout(() => {
      const nextStep = Math.min(step + 1, traceEvents.length - 1)
      setStep(nextStep)
      if (nextStep === traceEvents.length - 1) setIsPlaying(false)
    }, 500)
    return () => window.clearTimeout(timer)
  }, [isPlaying, step, traceEvents.length])

  async function loadReplay(executionId: number) {
    const requestId = replayRequestId.current + 1
    replayRequestId.current = requestId
    setIsPlaying(false)
    setStep(0)
    setTraceEvents([])
    setOutput([])
    setStatus('Loading replay')
    try {
      const [executionResponse, sourceResponse, traceResponse] = await Promise.all([
        executionApi.getById(executionId),
        executionApi.getSource(executionId),
        executionApi.getTraceEvents(executionId),
      ])
      if (requestId !== replayRequestId.current) return
      const execution = executionResponse.data
      setCode(sourceResponse.data.sourceCode)
      const stdoutLines = execution.stdout.split(/\r?\n/).filter((line) => line.length > 0)
      const stderrLines = execution.stderr.split(/\r?\n/).filter((line) => line.length > 0)
      setOutput(stdoutLines.length
        ? stdoutLines
        : stderrLines.length
          ? stderrLines
          : ['Program completed with no output.'])
      setTraceEvents(traceResponse.data)
      setStep(0)
      setStatus(execution.status === 'SUCCESS' ? 'Success' : 'Error')
    } catch {
      if (requestId !== replayRequestId.current) return
      setTraceEvents([])
      setStatus('Error')
      setOutput(['Unable to load this execution replay.'])
    }
  }

  function openProjectManager() {
    setProjectManagerOpen(true)
    setEditingProjectId(null)
    setProjectName('')
    setProjectDescription('')
    setProjectError('')
  }

  function editProject(project: Project) {
    setEditingProjectId(project.id)
    setProjectName(project.name)
    setProjectDescription(project.description ?? '')
    setProjectError('')
  }

  async function saveProject(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setProjectError('')
    try {
      if (editingProjectId) {
        const response = await projectApi.update(
          editingProjectId,
          projectName,
          projectDescription,
        )
        setProjects((items) => items.map((project) =>
          project.id === editingProjectId ? response.data : project
        ))
      } else {
        const response = await projectApi.create(projectName, projectDescription)
        setProjects((items) => [response.data, ...items])
      }
      setEditingProjectId(null)
      setProjectName('')
      setProjectDescription('')
    } catch (error: unknown) {
      setProjectError(error instanceof Error ? error.message : 'Unable to save project.')
    }
  }

  async function deleteProject(projectId: number) {
    setProjectError('')
    try {
      await projectApi.delete(projectId)
      setProjects((items) => items.filter((project) => project.id !== projectId))
      if (editingProjectId === projectId) {
        setEditingProjectId(null)
        setProjectName('')
        setProjectDescription('')
      }
    } catch (error: unknown) {
      setProjectError(error instanceof Error ? error.message : 'Unable to delete project.')
    }
  }

  function handleEditorDidMount(editor: MonacoEditor.IStandaloneCodeEditor) {
    editorRef.current = editor
    setEditorReady(true)
  }

  async function runCode() {
    replayRequestId.current += 1
    setIsRunning(true)
    setStatus('Running')
    setStep(0)
    setTraceEvents([])
    setIsPlaying(false)
    setOutput([])
    setConsoleOpen(true)
    try {
      const response = await executionApi.execute(code, projects[0]?.id)
      const execution = response.data
      const stdoutLines = execution.stdout
        .split(/\r?\n/)
        .filter((line) => line.length > 0)
      const stderrLines = execution.stderr
        .split(/\r?\n/)
        .filter((line) => line.length > 0)
      setOutput(stdoutLines.length
        ? stdoutLines
        : stderrLines.length
          ? stderrLines
          : ['Program completed with no output.'])
      setStatus(execution.status === 'SUCCESS' ? 'Success' : 'Error')
      setHistory((items) => [
        {
          id: `TL-${execution.id}`,
          executionId: execution.id,
          name: 'Main.java',
          time: 'Just now',
          status: execution.status === 'SUCCESS' ? 'Success' : 'Error',
        },
        ...items,
      ])
      const traceResponse = await executionApi.getTraceEvents(execution.id)
      setTraceEvents(traceResponse.data)
      setStep(0)
    } catch (error: unknown) {
      setStatus('Error')
      setOutput([error instanceof Error ? error.message : 'Execution request failed.'])
    } finally {
      setIsRunning(false)
    }
  }

  function resetTrace() {
    setIsPlaying(false)
    setStep(0)
    setStatus('Paused')
  }

  const stepNext = () => {
    setIsPlaying(false)
    setStep((value) => Math.min(value + 1, traceEvents.length - 1))
  }
  const stepBack = () => {
    setIsPlaying(false)
    setStep((value) => Math.max(value - 1, 0))
  }
  const toggleReplay = () => {
    if (isPlaying) {
      setIsPlaying(false)
    } else {
      if (step >= traceEvents.length - 1) setStep(0)
      setIsPlaying(true)
    }
  }

  return (
    <main className="app-shell">
      <header className="topbar">
        <div className="brand">
          <div className="brand-mark"><span /></div>
          <span>TraceLab</span>
        </div>
        <div className="workspace-name">
          <span>Workspace</span>
          <ChevronRight size={14} />
          <strong>Main.java</strong>
        </div>
        <div className="top-actions">
          <button className="icon-button" aria-label="Execution history"><Archive size={18} /></button>
          <button className="icon-button" aria-label="Settings"><Settings size={18} /></button>
          <span className="account-email" title={userEmail}>{userEmail}</span>
          <button className="avatar" aria-label="Sign out" title="Sign out" onClick={onLogout}>
            <UserRound size={16} />
          </button>
        </div>
      </header>

      <div className="workspace">
        <aside className="sidebar">
          <div className="sidebar-header">
            <button className="project-switcher" onClick={openProjectManager}>
              <Folder size={15} />
              <span>{projects[0]?.name ?? 'Java project'}</span>
              <ChevronDown size={14} />
            </button>
            <button className="icon-button" aria-label="Collapse sidebar"><PanelLeft size={16} /></button>
          </div>

          <div className="tree">
            <div className="tree-row"><ChevronDown size={13} /><Folder size={15} /><span>src</span></div>
            <div className="tree-row active"><span className="tree-indent" /><FileCode2 size={15} /><span>Main.java</span></div>
          </div>

          <div className="history-section">
            <div className="section-heading">
              <span>Run history</span>
              <Clock3 size={14} />
            </div>
            {history.map((run) => (
              <button className="history-row" key={run.id} onClick={() => void loadReplay(run.executionId)}>
                <div className={`run-status ${run.status.toLowerCase()}`}>
                  {run.status === 'Success' ? <Circle size={8} fill="currentColor" /> : <Circle size={8} />}
                </div>
                <div className="history-copy">
                  <strong>{run.name}</strong>
                  <span>{run.id} · {run.time}</span>
                </div>
              </button>
            ))}
          </div>
        </aside>

        <section className="center-pane">
          <div className="editor-toolbar">
            <div className="file-tab">
              <span className="java-badge">J</span>
              <span>Main.java</span>
              <span className="dirty-dot" />
              <button aria-label="Close tab"><ChevronDown size={13} /></button>
            </div>
            <div className="run-controls">
              <button className="run-button" onClick={runCode} disabled={isRunning}>
                {isRunning ? <Pause size={15} fill="currentColor" /> : <Play size={15} fill="currentColor" />}
                {isRunning ? 'Running' : 'Run'}
              </button>
              <button className="icon-button" aria-label="More actions"><MoreHorizontal size={18} /></button>
            </div>
          </div>

          <div className="editor-area">
            <Editor
              height="100%"
              language="java"
              value={code}
              theme="vs-dark"
              onChange={(value) => setCode(value ?? '')}
              onMount={handleEditorDidMount}
              options={{
                fontFamily: "'JetBrains Mono', 'Cascadia Code', Consolas, monospace",
                fontSize: 14,
                lineHeight: 22,
                minimap: { enabled: false },
                glyphMargin: true,
                lineNumbersMinChars: 3,
                folding: false,
                padding: { top: 12 },
                scrollBeyondLastLine: false,
                renderLineHighlight: 'none',
                overviewRulerBorder: false,
                automaticLayout: true,
              }}
            />
          </div>

          <div className={`console-panel ${consoleOpen ? '' : 'collapsed'}`}>
            <div className="console-header">
              <button onClick={() => setConsoleOpen((value) => !value)}>
                <Terminal size={15} />
                <span>Console</span>
                <ChevronDown size={14} className={consoleOpen ? '' : 'closed'} />
              </button>
              <span className={`status-badge ${status.toLowerCase()}`}>
                <span /> {status}
              </span>
            </div>
            {consoleOpen && (
              <div className="console-output">
                {output.length ? output.map((line, index) => (
                  <div key={`${line}-${index}`}><span>{index + 1}</span>{line}</div>
                )) : <div className="console-placeholder">Running Main.java...</div>}
              </div>
            )}
          </div>
        </section>

        <aside className="debug-panel">
          <div className="debug-header">
            <div>
              <span className="live-dot" />
              <strong>Execution</strong>
            </div>
            <button className="icon-button" aria-label="Reset trace" onClick={resetTrace}><RotateCcw size={15} /></button>
          </div>

          <div className="step-controls">
            <button aria-label="Previous step" onClick={stepBack} disabled={step === 0}><ChevronLeft size={17} /></button>
            <button
              className="pause-button"
              aria-label={isPlaying ? 'Pause replay' : 'Play replay'}
              onClick={toggleReplay}
              disabled={traceEvents.length < 2}
            >
              {isPlaying ? <Pause size={15} fill="currentColor" /> : <Play size={15} fill="currentColor" />}
            </button>
            <button aria-label="Next step" onClick={stepNext} disabled={traceEvents.length === 0 || step >= traceEvents.length - 1}><ChevronRight size={17} /></button>
            <button aria-label="Step over" onClick={stepNext} disabled={traceEvents.length === 0 || step >= traceEvents.length - 1}><SkipForward size={16} /></button>
            <span>{traceEvents.length ? step + 1 : 0} / {traceEvents.length}</span>
          </div>

          <div className="timeline">
            <input
              aria-label="Execution timeline"
              type="range"
              min="0"
              max={Math.max(traceEvents.length - 1, 0)}
              value={step}
              disabled={traceEvents.length === 0}
              onChange={(event) => {
                setIsPlaying(false)
                setStep(Number(event.target.value))
              }}
              style={{ '--progress': `${traceEvents.length > 1 ? (step / (traceEvents.length - 1)) * 100 : 0}%` } as React.CSSProperties}
            />
            <div className="timeline-meta">
              <span>Line {currentSourceLine ?? '—'}</span>
              <strong>{currentStep.event}</strong>
            </div>
          </div>

          <div className="inspector-tabs">
            <button className={activeTab === 'variables' ? 'active' : ''} onClick={() => setActiveTab('variables')}>Variables</button>
            <button className={activeTab === 'stack' ? 'active' : ''} onClick={() => setActiveTab('stack')}>Call stack</button>
          </div>

          {activeTab === 'variables' ? (
            <div className="variables">
              {Object.entries(replayState.variables).map(([name, value]) => (
                <div className="variable-row" key={name}>
                  <div><ChevronRight size={12} /><span>{name}</span></div>
                  <code>{value}</code>
                </div>
              ))}
              {Object.keys(replayState.variables).length === 0 && (
                <div className="empty-state">No variables at this step</div>
              )}
            </div>
          ) : (
            <div className="stack">
              {replayState.stack.length ? replayState.stack.map((frame, index) => (
                <div className="stack-row" key={`${frame}-${index}`}>
                  <span>{index}</span>
                  <div>
                    <strong>{parseStackFrame(frame).methodName}</strong>
                    <small>
                      Main.java:{parseStackFrame(frame).lineNumber ?? '—'}
                    </small>
                  </div>
                </div>
              )) : <div className="empty-state">No frames on stack</div>}
            </div>
          )}

          <div className="trace-location">
            <span>Source location</span>
            <strong>Main.java:{currentSourceLine ?? '—'}</strong>
          </div>
        </aside>
      </div>

      {projectManagerOpen && (
        <div className="project-modal-backdrop" role="presentation" onMouseDown={(event) => {
          if (event.target === event.currentTarget) setProjectManagerOpen(false)
        }}>
          <section className="project-modal" role="dialog" aria-modal="true" aria-labelledby="project-manager-title">
            <div className="project-modal-header">
              <div>
                <span>Workspace</span>
                <h2 id="project-manager-title">Projects</h2>
              </div>
              <button className="icon-button" type="button" aria-label="Close projects" onClick={() => setProjectManagerOpen(false)}>
                ×
              </button>
            </div>

            <form className="project-form" onSubmit={saveProject}>
              <label htmlFor="project-name">Name</label>
              <input
                id="project-name"
                required
                maxLength={100}
                value={projectName}
                onChange={(event) => setProjectName(event.target.value)}
                placeholder="Project name"
              />
              <label htmlFor="project-description">Description</label>
              <textarea
                id="project-description"
                maxLength={500}
                value={projectDescription}
                onChange={(event) => setProjectDescription(event.target.value)}
                placeholder="Optional description"
              />
              <button className="project-save" type="submit" disabled={!projectName.trim()}>
                {editingProjectId ? 'Save changes' : <><Plus size={14} /> Create project</>}
              </button>
            </form>

            {projectError && <p className="project-error" role="alert">{projectError}</p>}

            <div className="project-list">
              {projectLoading ? (
                <p>Loading projects...</p>
              ) : projects.length === 0 ? (
                <p>No projects yet.</p>
              ) : projects.map((project) => (
                <article className="project-row" key={project.id}>
                  <button className="project-copy" type="button" onClick={() => editProject(project)}>
                    <strong>{project.name}</strong>
                    {project.description && <span>{project.description}</span>}
                  </button>
                  <button className="project-delete" type="button" aria-label={`Delete ${project.name}`} onClick={() => void deleteProject(project.id)}>
                    <Trash2 size={15} />
                  </button>
                </article>
              ))}
            </div>
          </section>
        </div>
      )}
    </main>
  )
}

function App() {
  const [user, setUser] = useState<Pick<AuthUser, 'email'> | null>(() => {
    const token = window.localStorage.getItem(AUTH_TOKEN_KEY)
    const email = window.localStorage.getItem('tracelab.userEmail')
    return token && email ? { email } : null
  })

  function handleAuthenticated(authenticatedUser: AuthUser, token: string) {
    window.localStorage.setItem(AUTH_TOKEN_KEY, token)
    window.localStorage.setItem('tracelab.userEmail', authenticatedUser.email)
    setUser(authenticatedUser)
  }

  function handleLogout() {
    window.localStorage.removeItem(AUTH_TOKEN_KEY)
    window.localStorage.removeItem('tracelab.userEmail')
    setUser(null)
  }

  return user
    ? <Workspace userEmail={user.email} onLogout={handleLogout} />
    : <AuthScreen onAuthenticated={handleAuthenticated} />
}

export default App
