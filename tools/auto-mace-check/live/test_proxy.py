"""The loopback relay retains measured timing and fails closed on a stuck profile."""
import io
import json
import unittest
from unittest.mock import Mock
from proxy import read_profile


class ProfileRead(unittest.IsolatedAsyncioTestCase):
    async def test_windows_replace_retries_the_new_profile(self):
        path = Mock()
        path.exists.return_value = True
        path.read_text.side_effect = [PermissionError('replace in progress'), '{"one_way_ms":50,"jitter_ms":15}']
        trace = io.StringIO()
        self.assertEqual(await read_profile(path, trace), {'one_way_ms': 50, 'jitter_ms': 15})
        self.assertEqual(json.loads(trace.getvalue())['profile_read_retry'], 1)

    async def test_persistent_failure_is_bounded_and_visible(self):
        path = Mock()
        path.exists.return_value = True
        path.read_text.side_effect = PermissionError('locked')
        trace = io.StringIO()
        with self.assertRaises(PermissionError):
            await read_profile(path, trace)
        self.assertEqual(path.read_text.call_count, 5)
        self.assertEqual(len(trace.getvalue().splitlines()), 5)

    async def test_invalid_json_is_not_a_cached_success(self):
        path = Mock()
        path.exists.return_value = True
        path.read_text.return_value = '{'
        with self.assertRaises(json.JSONDecodeError):
            await read_profile(path, io.StringIO())


if __name__ == '__main__':
    unittest.main()
