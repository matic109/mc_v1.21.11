"""Built by Olivia — https://discord.gg/TuYdwURgMH
Keep ordinary violations visible even inside positive-control windows.
"""
import unittest
from analyze import positive_control_log, positive_control_ncp, complete_receipt


class ControlIsolation(unittest.TestCase):
    def test_only_the_injected_check_is_isolated(self):
        self.assertTrue(positive_control_log({'window': 'positive-control', 'line': 'Maceattacker failed BadPacketsD (x1)'}))
        self.assertTrue(positive_control_ncp({'window': 'positive-control-cleanup', 'player': 'Maceattacker', 'details': 'check=NET_WRONGTURN,added=1'}))
        for window in ['startup', 'active-stationary', 'positive-control', 'positive-control-cleanup']:
            self.assertFalse(positive_control_log({'window': window, 'line': 'Maceattacker failed TimerLimit (x1)'}))
            self.assertFalse(positive_control_ncp({'window': window, 'player': 'Maceattacker', 'details': 'check=MOVING_SURVIVALFLY,added=8'}))

    def test_an_ordinary_bad_rotation_still_fails(self):
        self.assertFalse(positive_control_log({'window': 'active-stationary', 'line': 'Maceattacker failed BadPacketsD (x1)'}))
        self.assertFalse(positive_control_ncp({'window': 'active-stationary', 'player': 'Maceattacker', 'details': 'check=NET_WRONGTURN,added=1'}))

    def test_the_other_player_is_never_the_injected_control(self):
        self.assertFalse(positive_control_log({'window': 'positive-control', 'line': 'Macetarget failed BadPacketsD (x1)'}))
        self.assertFalse(positive_control_ncp({'window': 'positive-control', 'player': 'Macetarget', 'details': 'check=NET_WRONGTURN,added=1'}))


class Drains(unittest.TestCase):
    def test_complete_numeric_counts_are_required(self):
        self.assertTrue(complete_receipt({'complete': True, 'submitted': 14, 'written': 14}))
        for receipt in [{}, {'complete': True}, {'complete': True, 'submitted': 14, 'written': 13},
                        {'complete': False, 'submitted': 14, 'written': 14},
                        {'complete': True, 'submitted': -1, 'written': -1},
                        {'complete': True, 'submitted': True, 'written': True}]:
            self.assertFalse(complete_receipt(receipt), receipt)


if __name__ == '__main__':
    unittest.main()
