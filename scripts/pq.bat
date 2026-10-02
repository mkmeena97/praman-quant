@echo off
rem Runs scripts\pq.ps1 with any arguments, e.g.  scripts\pq.bat -Full
rem Works from Command Prompt or PowerShell, no execution-policy change needed.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0pq.ps1" %*
