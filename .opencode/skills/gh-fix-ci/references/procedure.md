# Fix failing GitHub Actions checks

## Overview

Use gh to locate failing PR checks, fetch GitHub Actions logs, identify the cause and complete the fix the user authorized. A request to fix CI already authorizes ordinary implementation and verification; do not request approval again for those steps. If the user requested analysis, planning or a draft only, stay within that scope. Ask only about a material unresolved choice or a required gate outside the authorization.

Prereq: authenticate with the standard GitHub CLI once (for example, run `gh auth login`), then confirm with `gh auth status` (repo + workflow scopes are typically required).

## Inputs

- `repo`: path inside the repo (default `.`)
- `pr`: PR number or URL (optional; defaults to current branch PR)
- `gh` authentication for the repo host

## Quick start

- `python "<path-to-skill>/scripts/inspect_pr_checks.py" --repo "." --pr "<number-or-url>"`
- Add `--json` if you want machine-friendly output for summarization.

## Workflow

1. Verify gh authentication.
   - Run `gh auth status` in the repo.
   - If unauthenticated, ask the user to run `gh auth login` (ensuring repo + workflow scopes) before proceeding.
2. Resolve the PR.
   - Prefer the current branch PR: `gh pr view --json number,url`.
   - If the user provides a PR number or URL, use that directly.
3. Inspect failing checks (GitHub Actions only).
   - Use the run/job identity and failure classification below to distinguish the original failure from later cascading errors.
   - Preferred: run the bundled script (handles gh field drift and job-log fallbacks):
     - `python "<path-to-skill>/scripts/inspect_pr_checks.py" --repo "." --pr "<number-or-url>"`
     - Add `--json` for machine-friendly output.
   - Manual fallback:
     - `gh pr checks <pr> --json name,state,bucket,link,startedAt,completedAt,workflow`
       - If a field is rejected, rerun with the available fields reported by `gh`.
     - For each failing check, extract the run id from `detailsUrl` and run:
       - `gh run view <run_id> --json name,workflowName,conclusion,status,url,event,headBranch,headSha`
       - `gh run view <run_id> --log`
     - If the run log says it is still in progress, fetch job logs directly:
       - `gh api "/repos/<owner>/<repo>/actions/jobs/<job_id>/logs" > "<path>"`
4. Scope non-GitHub Actions checks.
   - If `detailsUrl` is not a GitHub Actions run, label it as external and only report the URL.
   - Do not attempt Buildkite or other providers; keep the workflow lean.
5. Summarize failures for the user.
   - Provide the failing check name, run URL (if any), and a concise log snippet.
   - Call out missing logs explicitly.
6. Choose the smallest fix supported by the logs and current code.
   - Preserve unrelated changes and describe the intended correction briefly.
7. Implement and verify the authorized fix.
   - Run relevant tests, commit on a separate branch, push and open or update the PR according to the repository workflow. Do not turn these routine steps into new approval gates.
8. Complete the repository workflow.
   - Verify required CI on the final head SHA and apply the configured review policy, then merge and verify the main branch unless the user explicitly limited the task to analysis or a draft. A real failing required check remains a blocker.

## Run identity and first failing boundary

Сохрани вместе PR/head SHA, workflow, run ID, номер попытки `run_attempt`, job ID и фактически выбранный runner. Повторная попытка того же run может иметь другие jobs и журналы; нужный набор относится к проверяемому SHA и попытке.

Раздели результат на ошибку продукта/теста, подготовки среды/runner, отмену и неизвестный исход из-за отсутствующих журналов. Внутри упавшего job найди первый содержательный сбой до ошибок загрузки артефактов, post-step и итогового exit code. Для составного пути «workflow → setup → сборка → тест → публикация» сравни вход, версию инструмента, рабочий каталог и выход на первой границе, где данные расходятся с рабочим примером.

Короткая запись гипотезы: «в шаге X отсутствует Y; это подтверждается Z; проверка W отличит эту причину от альтернативы». После исправления сопоставь исходный симптом и результат целевой проверки. Для недоступных общих run logs используй журнал точного job, как в основном маршруте выше.

Если ссылка содержит job ID, сначала читай журнал этого job: общий run может содержать более раннюю, но постороннюю ошибку параллельного задания. Недоступный журнал конкретного job сохраняет статус pending/unavailable; журнал другого задания его не заменяет.

После обязательных проверок выбирай глубину разбора flaky CI по влиянию и повторяемости. Блокирующий или повторный сбой требует проверки причины и целевого исправления; для единичного неблокирующего случая достаточно краткой записи симптома, ключевых проверок, установленной причины (либо «не установлена») и доказательства результата. Сохраняй SHA, попытку и исходный журнал первого сбоя. Успешный rerun показывает результат повтора и сам по себе не доказывает устранение причины.

Источники: [OpenAI gh-fix-ci](https://github.com/openai/skills/blob/main/skills/.curated/gh-fix-ci/SKILL.md), [systematic-debugging](https://github.com/obra/superpowers/blob/main/skills/systematic-debugging/SKILL.md). Перенесены приёмы чтения журналов и проверки гипотезы.

## Bundled Resources

### scripts/inspect_pr_checks.py

Fetch failing PR checks, pull GitHub Actions logs, and extract a failure snippet. Exits non-zero when failures remain so it can be used in automation.

Usage examples:
- `python "<path-to-skill>/scripts/inspect_pr_checks.py" --repo "." --pr "123"`
- `python "<path-to-skill>/scripts/inspect_pr_checks.py" --repo "." --pr "https://github.com/org/repo/pull/123" --json`
- `python "<path-to-skill>/scripts/inspect_pr_checks.py" --repo "." --max-lines 200 --context 40`
