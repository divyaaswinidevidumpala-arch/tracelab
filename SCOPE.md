# TraceLab v1 Scope

## Product goal

TraceLab is a Java learning and debugging workspace that lets a user run a program, inspect what happened, and move through its execution one step at a time or by replaying a saved run.

## In scope

- Edit Java source in a browser-based code editor with Java syntax highlighting and line numbers.
- Submit source code to compile and run, and show program output, compiler diagnostics, runtime errors, and execution status.
- Capture an ordered execution trace with source locations, method entry and exit, and changes to inspectable local variables.
- Debug a run step by step and inspect the current source line, local variables, call stack, and console output.
- Save execution history and replay a completed trace, including moving backward and forward through recorded states.

## Initial user workflow

1. Open the coding workspace and edit a Java program.
2. Run the program and inspect output or diagnostics.
3. Start or open a trace and step through its recorded execution state.
4. Reopen a past execution and navigate its timeline.

## V1 acceptance criteria

- A user can edit and submit a Java program without leaving the workspace.
- Successful runs display captured standard output; failed compilations and runtime errors are distinguishable and readable.
- Trace events are ordered and associated with source locations where available.
- At a paused step, the displayed source location, variables, and call stack correspond to that point in the execution.
- A completed run can be reopened, and previous/next/timeline navigation reconstructs the recorded state consistently.
- User-submitted code runs outside the API process in disposable, strongly isolated workers with enforced time and memory limits. The API does not execute submitted code directly.

## Out of scope for the first release

- AI-generated explanations, hints, or debugging suggestions.
- Collaborative editing, team workspaces, and public sharing.
- Support for languages other than Java.
- Arbitrary network access or persistent access from submitted programs.

## Product surfaces

- Coding and debugging workspace.
- Execution history and replay.
- Account registration and login, if needed to persist a user's projects and history across sessions.

## Technical direction

- React and TypeScript frontend with Monaco Editor.
- Spring Boot API and a separate Java execution worker.
- JDI-based debugging and trace capture.
- PostgreSQL for persisted users, projects, and execution history.

These are initial scope decisions, not deployment guarantees. Worker isolation and trace fidelity must be validated before exposing execution to the public internet.