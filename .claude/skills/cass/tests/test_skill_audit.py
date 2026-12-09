"""Проверки различения попыток, результата, fixtures и дочерних сессий без экспорта переписки."""
import json
import os
from pathlib import Path
import subprocess
import sqlite3
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'scripts/audit_skills.py'
TIME = '2026-10-15T12:00:00+00:00'


class SkillAuditTests(unittest.TestCase):
    def test_reads_deduplication_failures_and_privacy(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            repo, home, out = root / 'repo', root / 'home', root / 'aggregates'
            skill = repo / 'example'
            skill.mkdir(parents=True)
            (skill / 'SKILL.md').write_text('---\nname: example\ndescription: test\n---\n# Example\n', encoding='utf-8')
            logs = home / '.codex/sessions'
            logs.mkdir(parents=True)

            def history(sid, source='vscode'):
                rows = [dict(type='session_meta', payload=dict(id=sid, cwd=str(repo), source=source)),
                        dict(timestamp=TIME, type='response_item', payload=dict(type='message',
                             content='example/SKILL.md STARTUP_LIST_NOT_USE PRIVATE_MARKER'))]
                for cid, result in [('ok', 'name: example\n# Example\nPRIVATE_MARKER'),
                                    ('blocked', 'PreToolUse: Command blocked. ParserError PRIVATE_MARKER')]:
                    rows.append(dict(timestamp=TIME, type='response_item', payload=dict(type='function_call',
                                     name='exec_command', arguments=json.dumps({'cmd': 'Get-Content example/SKILL.md'}), call_id=cid)))
                    rows.append(dict(timestamp=TIME, type='response_item', payload=dict(type='function_call_output',
                                     output=result, call_id=cid)))
                return '\n'.join(json.dumps(r) for r in rows)

            (logs / 'first.jsonl').write_text(history('one'), encoding='utf-8')
            archive = home / '.codex/archived_sessions'
            archive.mkdir(parents=True)
            (archive / 'copy.jsonl').write_text(history('one'), encoding='utf-8')
            (logs / 'child.jsonl').write_text(history('child', {'subagent': 'parent'}), encoding='utf-8')
            (logs / 'fixture.jsonl').write_text(history('fixture', 'test-fixture'), encoding='utf-8')
            result = subprocess.run([sys.executable, '-X', 'utf8', str(SCRIPT), '--repo', str(repo),
                                     '--home', str(home), '--since', '2026-10-01T00:00:00Z',
                                     '--until', '2026-11-01T00:00:00Z', '--output', str(out)],
                                    capture_output=True, text=True, encoding='utf-8', env={**os.environ, 'CODEX_SESSION_ID': ''})
            self.assertEqual(result.returncode, 0, result.stderr)
            summary = json.loads((out / 'summary.json').read_text(encoding='utf-8'))
            data = summary['agents']['codex']
            self.assertEqual((data['sessions'], data['child_sessions']), (1, 1))
            stats = data['skills'][0]
            self.assertEqual((stats['calls'], stats['confirmed_calls'], stats['blocked_calls']), (2, 1, 1))
            self.assertEqual(summary['coverage']['excluded_fixtures'], 1)
            self.assertEqual(summary['coverage']['duplicates'], 1)
            self.assertEqual(data['error_categories']['shell'], 1)
            for artifact in out.glob('*.json'):
                self.assertNotIn('PRIVATE_MARKER', artifact.read_text(encoding='utf-8'))


class CorpusRegressionTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.home, self.repo = self.root / 'home', self.root / 'repo'
        skill = self.repo / 'example'
        skill.mkdir(parents=True)
        (skill / 'SKILL.md').write_text('---\nname: example\ndescription: test\n---\n# Example\n', encoding='utf-8')

    def jsonl(self, agent, rows):
        path = self.home / ('.codex/sessions' if agent == 'codex' else '.claude/projects/project') / 'session.jsonl'
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text('\n'.join(json.dumps(row) for row in rows), encoding='utf-8')

    def opencode(self, parts, message_time=None):
        path = self.home / '.local/share/opencode/opencode.db'
        path.parent.mkdir(parents=True)
        with sqlite3.connect(path) as con:
            con.executescript('CREATE TABLE session(id TEXT, directory TEXT, parent_id TEXT);'
                              'CREATE TABLE message(session_id TEXT, time_created INTEGER);'
                              'CREATE TABLE part(session_id TEXT, time_created INTEGER, data TEXT);')
            con.execute('INSERT INTO session VALUES(?,?,NULL)', ('opencode-one', str(self.repo)))
            con.execute('INSERT INTO message VALUES(?,?)', ('opencode-one', message_time or 1792065600000))
            for timestamp, data in parts:
                con.execute('INSERT INTO part VALUES(?,?,?)', ('opencode-one', timestamp, json.dumps(data) if isinstance(data, dict) else data))
        con.close()

    def audit(self):
        out = self.root / 'aggregates'
        result = subprocess.run([sys.executable, '-X', 'utf8', str(SCRIPT), '--repo', str(self.repo),
                                 '--home', str(self.home), '--since', '2026-10-01T00:00:00Z',
                                 '--until', '2026-11-01T00:00:00Z', '--output', str(out)],
                                capture_output=True, text=True, encoding='utf-8',
                                env={**os.environ, 'CODEX_SESSION_ID': '', 'CODEX_THREAD_ID': ''})
        self.assertEqual(result.returncode, 0, result.stderr)
        for artifact in out.glob('*.json'):
            self.assertNotIn('PRIVATE_MARKER', artifact.read_text(encoding='utf-8'))
        return json.loads((out / 'summary.json').read_text(encoding='utf-8'))

    def test_namespaced_file_read_is_counted(self):
        self.jsonl('codex', [
            dict(timestamp=TIME, type='response_item', payload=dict(type='function_call', name='filesystem.read_file',
                 arguments=json.dumps({'path': 'example/SKILL.md'}), call_id='read')),
            dict(timestamp=TIME, type='response_item', payload=dict(type='function_call_output', call_id='read',
                 output='name: example\n# Example\nPRIVATE_MARKER')),
        ])
        stats = self.audit()['agents']['codex']['skills'][0]
        self.assertEqual((stats['calls'], stats['confirmed_calls']), (1, 1))

    def test_claude_error_flag_counts_a_failed_attempt(self):
        self.jsonl('claude', [
            dict(timestamp=TIME, sessionId='claude-one', type='assistant', message={'content': [
                dict(type='tool_use', id='read', name='Read', input={'file_path': 'example/SKILL.md'})]}),
            dict(timestamp=TIME, sessionId='claude-one', type='user', message={'content': [
                dict(type='tool_result', tool_use_id='read', is_error=True, content='Permission denied PRIVATE_MARKER')]}),
        ])
        stats = self.audit()['agents']['claude_code']['skills'][0]
        self.assertEqual((stats['calls'], stats['confirmed_calls'], stats['failed_calls']), (1, 0, 1))

    def test_opencode_error_state_is_not_a_success(self):
        self.opencode([(1792065600000, dict(type='tool', tool='read', callID='read', state={
            'status': 'error', 'input': {'filePath': 'example/SKILL.md'},
            'error': 'FileNotFoundError PRIVATE_MARKER'}))])
        stats = self.audit()['agents']['opencode']['skills'][0]
        self.assertEqual((stats['calls'], stats['confirmed_calls'], stats['failed_calls']), (1, 0, 1))

    def test_opencode_part_in_period_with_older_message_is_included(self):
        self.opencode([(1792065600000, dict(type='tool', tool='read', callID='read', state={
            'status': 'completed', 'input': {'filePath': 'example/SKILL.md'},
            'output': 'name: example\n# Example\nPRIVATE_MARKER'}))], message_time=1790726400000)
        self.assertEqual(self.audit()['agents']['opencode']['sessions'], 1)

    def test_malformed_opencode_part_does_not_abort_other_evidence(self):
        self.opencode([(1792065600000, '{broken'), (1792065600001, dict(type='tool', tool='read', callID='read', state={
            'status': 'completed', 'input': {'filePath': 'example/SKILL.md'}, 'output': 'name: example'}))])
        summary = self.audit()
        self.assertEqual(summary['coverage']['parse_errors'], 1)
        self.assertEqual(summary['agents']['opencode']['skills'][0]['confirmed_calls'], 1)

    def test_non_object_jsonl_row_does_not_abort_other_evidence(self):
        self.jsonl('codex', [[], dict(timestamp=TIME, type='response_item', payload={'type': 'message', 'content': 'PRIVATE_MARKER'})])
        summary = self.audit()
        self.assertEqual(summary['coverage']['parse_errors'], 1)
        self.assertEqual(summary['agents']['codex']['sessions'], 1)

    def test_fixture_copy_cannot_hide_a_real_session_with_same_id(self):
        self.jsonl('codex', [dict(type='session_meta', payload=dict(id='same', source='vscode')),
                            dict(timestamp=TIME, type='response_item', payload={'type': 'message'})])
        fixture = self.home / '.codex/sessions/Fixtures/copy.jsonl'
        fixture.parent.mkdir()
        fixture.write_text('\n'.join(json.dumps(row) for row in [
            dict(type='session_meta', payload=dict(id='same', source='test-fixture')),
            dict(timestamp=TIME, type='response_item', payload=dict(type='function_call', name='exec_command',
                 arguments='Get-Content example/SKILL.md', call_id='fixture')),
        ]), encoding='utf-8')
        summary = self.audit()
        self.assertEqual(summary['agents']['codex']['sessions'], 1)
        self.assertEqual(summary['coverage']['excluded_fixtures'], 1)

    def test_source_metadata_is_not_exported_as_chat_content(self):
        self.jsonl('codex', [
            dict(type='session_meta', payload=dict(id='child', source={'subagent': 'PRIVATE_MARKER'})),
            dict(timestamp=TIME, type='response_item', payload={'type': 'message'}),
        ])
        self.assertEqual(self.audit()['agents']['codex']['child_sessions'], 1)

    def test_claude_success_date_bounds_and_partial_attempt(self):
        self.jsonl('claude', [
            dict(timestamp='2026-09-30T23:59:59Z', sessionId='claude-one', message={'content': [
                dict(type='tool_use', id='outside', name='Read', input={'file_path': 'example/SKILL.md'})]}),
            dict(timestamp=TIME, sessionId='claude-one', message={'content': [
                dict(type='tool_use', id='read', name='Read', input={'file_path': 'example/SKILL.md'})]}),
            dict(timestamp=TIME, sessionId='claude-one', message={'content': [
                dict(type='tool_result', tool_use_id='read', content=[{'type': 'text', 'text': 'name: example\nPRIVATE_MARKER'}])]}),
            dict(timestamp='2026-10-31T23:59:59Z', sessionId='claude-one', message={'content': [
                dict(type='tool_use', id='pending', name='Read', input={'file_path': 'example/SKILL.md'})]}),
            dict(timestamp='2026-11-01T00:00:01Z', sessionId='claude-one', message={'content': [
                dict(type='tool_result', tool_use_id='pending', content='name: example')]}),
        ])
        stats = self.audit()['agents']['claude_code']['skills'][0]
        self.assertEqual((stats['calls'], stats['confirmed_calls'], stats['failed_calls']), (2, 1, 0))


if __name__ == '__main__':
    unittest.main()
