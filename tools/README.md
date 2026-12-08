# Development tools

Benchmarking uses Java's HttpClient and WebSocket APIs plus the project's existing
test dependencies. No additional Python or Node packages are needed.

Run `powershell -ExecutionPolicy Bypass -File .\run.ps1 -Benchmark` from the root.
The report-generation script in this folder uses Python ReportLab, only when
regenerating the optional report PDF.
