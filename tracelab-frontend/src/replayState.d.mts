import type { TraceEvent } from './api'

export type ReplayState = {
  variables: Record<string, string>
  stack: string[]
}

export function getReplayState(events: TraceEvent[], step: number): ReplayState
export function getCurrentSourceLine(events: TraceEvent[], step: number): number | null
export function parseStackFrame(frame: string): {
  methodName: string
  lineNumber: number | null
}
