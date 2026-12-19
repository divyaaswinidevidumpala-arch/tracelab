import axios from 'axios'

export const AUTH_TOKEN_KEY = 'tracelab.accessToken'

export type AuthUser = {
  id: number
  email: string
}

export type AuthResponse = {
  accessToken: string
  tokenType: 'Bearer'
  expiresIn: number
  user: AuthUser
}

export type Project = {
  id: number
  name: string
  description: string | null
  createdAt: string
  updatedAt: string
}

export type ExecutionStatus =
  | 'SUCCESS'
  | 'COMPILATION_ERROR'
  | 'RUNTIME_ERROR'
  | 'TIMED_OUT'
  | 'EXECUTION_ERROR'

export type Execution = {
  id: number
  status: ExecutionStatus
  stdout: string
  stderr: string
  exitCode: number | null
  startedAt: string
  completedAt: string | null
  projectId: number | null
}

export type ExecutionSource = {
  id: number
  sourceCode: string
}

export type TraceEvent = {
  id: number
  executionId: number
  sequence: number
  lineNumber: number | null
  methodName: string | null
  eventType:
    | 'LINE_EXECUTED'
    | 'METHOD_ENTRY'
    | 'METHOD_EXIT'
    | 'VARIABLE_CHANGED'
    | 'PROGRAM_START'
    | 'PROGRAM_END'
  timestamp: string
  variablesJson: string | null
  callStackJson: string | null
}

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080',
  headers: { 'Content-Type': 'application/json' },
})

api.interceptors.request.use((config) => {
  const token = window.localStorage.getItem(AUTH_TOKEN_KEY)
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

export const authApi = {
  login(email: string, password: string) {
    return api.post<AuthResponse>('/api/auth/login', { email, password })
  },
  register(email: string, password: string) {
    return api.post<AuthResponse>('/api/auth/register', { email, password })
  },
}

export const projectApi = {
  getAll() {
    return api.get<Project[]>('/api/projects')
  },
  getById(id: number) {
    return api.get<Project>(`/api/projects/${id}`)
  },
  create(name: string, description?: string) {
    return api.post<Project>('/api/projects', {
      name,
      description: description?.trim() || null,
    })
  },
  update(id: number, name: string, description?: string) {
    return api.put<Project>(`/api/projects/${id}`, {
      name,
      description: description?.trim() || null,
    })
  },
  delete(id: number) {
    return api.delete<void>(`/api/projects/${id}`)
  },
}

export const executionApi = {
  execute(sourceCode: string, projectId?: number) {
    return api.post<Execution>('/api/executions', {
      sourceCode,
      projectId: projectId ?? null,
    })
  },
  getAll() {
    return api.get<Execution[]>('/api/executions')
  },
  getById(id: number) {
    return api.get<Execution>(`/api/executions/${id}`)
  },
  getSource(id: number) {
    return api.get<ExecutionSource>(`/api/executions/${id}/source`)
  },
  getTraceEvents(id: number) {
    return api.get<TraceEvent[]>(`/api/executions/${id}/trace-events`)
  },
}
