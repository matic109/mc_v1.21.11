"""Built by Olivia — https://discord.gg/TuYdwURgMH"""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("pearl_evidence", Path(__file__).with_name("analyze-evidence.py"))
evidence = importlib.util.module_from_spec(spec)
spec.loader.exec_module(evidence)
summary_spec = importlib.util.spec_from_file_location("pearl_summary", Path(__file__).with_name("summarize.py"))
summary = importlib.util.module_from_spec(summary_spec)
summary_spec.loader.exec_module(summary)
collector_spec = importlib.util.spec_from_file_location("pearl_collector", Path(__file__).with_name("collect-evidence.py"))
collector = importlib.util.module_from_spec(collector_spec)
collector_spec.loader.exec_module(collector)
correlation_spec = importlib.util.spec_from_file_location("pearl_correlation", Path(__file__).with_name("correlate-evidence.py"))
correlation = importlib.util.module_from_spec(correlation_spec)
correlation_spec.loader.exec_module(correlation)


class EvidenceCheck(unittest.TestCase):
    def test_passive_shutdown_flag_outside_lifecycle_is_retained(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "events-1.tsv").write_text(
                "nanos\tserver_tick\twindow\tevent\tdetails\n"
                "100\t1\tsetup\tCLOCK\twall_millis=1,nanoseconds=100\n"
                "150\t1\ttrial\tGRIM_FLAG\tcheck=Timer\n"
                "250\t2\ttrial\tGRIM_FLAG\tcheck=TimerLimit\n")
            matrices = [{"path": "candidate", "synchronized_context": {
                "window_source": "lifecycle-clock.json", "server_interval_nanos": [100, 200]}}]
            audit = collector.observer_session_audit(root, matrices, ["candidate"])
            self.assertTrue(audit["available"])
            self.assertEqual(len(audit["flags_outside_lifecycle_intervals"]), 1)
            self.assertEqual(audit["candidate_flags_outside_lifecycle_intervals"][0]["event"]["details"], "check=TimerLimit")

    def test_correlation_retains_cancelled_packet_and_uses_clock_bounds(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "checks.txt").write_text("RUN: 1970-01-01T00:00:01+00:00, Java=21\n")
            (root / "connection-01-packets.tsv").write_text(
                "ordinal\tclient_tick\twire_tick\tnanoseconds\tpacket\tdetails\n"
                "1\t1\t1\t1010000000\tTICK_END\t\n"
                "2\t2\t2\t1100000000\tTICK_END\t\n")
            (root / "connection-01-packets.tsv.clock.json").write_text(
                json.dumps({"wall_millis": 1000, "nanoseconds": 1000000000}))
            (root / "hotbar-delay-1-projectiles.json").write_text(
                json.dumps({"start_nanos": 2000000000, "end_nanos": 2200000000}))
            (root / "events-1.tsv").write_text(
                "nanos\tserver_tick\twindow\tevent\tdetails\n"
                "2000000000\t1\tsetup\tCLOCK\twall_millis=1000,nanoseconds=2000000000\n"
                "2009000000\t1\thotbar-delay-1\tBEFORE_CHECKS_CLIENT_TICK_END\tconnection=1,wire_tick=1,cancelled=false\n"
                "2010000000\t1\thotbar-delay-1\tGRIM_FLAG\tcheck=Timer,timerBalanceRealTime=2020000000\n"
                "2011000000\t1\thotbar-delay-1\tAFTER_CHECKS_CLIENT_TICK_END\tcancelled=true\n"
                "2300000000\t2\tsetup\tGRIM_FLAG\tcheck=BadPacketsR\n")
            result = correlation.correlate(root)
            self.assertEqual(result["flag_counts"], {"Timer": 1})
            self.assertEqual(result["ordinary_flag_counts"], {"Timer": 1})
            flag = result["flags"][0]
            self.assertEqual(flag["trial_intervals"], ["hotbar-delay-1"])
            self.assertEqual(flag["balance_ahead_of_event_ms"], 10)
            self.assertEqual(flag["last_packet_before_checks"]["event"], "BEFORE_CHECKS_CLIENT_TICK_END")
            self.assertEqual(flag["client_preceding_400ms"][0]["packets"][0]["packet"], "TICK_END")
            self.assertEqual(flag["server_following_400ms"][0]["details"], "cancelled=true")

    def test_passive_flags_survive_console_suppression_and_control_is_exact(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "checks.txt").write_text("RUN: 1970-01-01T00:00:01+00:00, Java=21\n")
            (root / "connection-01-packets.tsv").write_text(
                "ordinal\tclient_tick\twire_tick\tnanoseconds\tpacket\tdetails\n"
                "1\t1\t1\t1100000000\tTICK_END\t\n")
            (root / "connection-01-packets.tsv.clock.json").write_text(
                json.dumps({"wall_millis": 1000, "nanoseconds": 1000000000}))
            source = root / "events-1.tsv"
            source.write_text(
                "nanos\tserver_tick\twindow\tevent\tdetails\n"
                "2000000000\t1\tsetup\tCLOCK\twall_millis=1000,nanoseconds=2000000000\n"
                "2009000000\t1\tpositive-control\tBEFORE_CHECKS_PLAYER_ROTATION\tlook=true,pitch=100.0\n"
                "2010000000\t1\tpositive-control\tGRIM_FLAG\tcheck=BadPacketsD\n"
                "2020000000\t1\tpositive-control\tBEFORE_CHECKS_PONG\tid=1\n"
                "2021000000\t1\tpositive-control\tGRIM_FLAG\tcheck=PacketOrderO\n"
                "2030000000\t1\tpositive-control\tBEFORE_CHECKS_PLAYER_ROTATION\tlook=true,pitch=20.0\n"
                "2031000000\t1\tpositive-control\tGRIM_FLAG\tcheck=BadPacketsD\n")
            context = correlation.correlate(root)
            self.assertEqual(context["ordinary_flag_counts"], {"PacketOrderO": 1, "BadPacketsD": 1})
            self.assertEqual([row["expected_detection_control"] for row in context["flags"]], [True, False, False])
            (root / "synchronized-context.json").write_text(json.dumps(context))
            report = collector.matrix(root, root)
            self.assertFalse(report["ordinary_retained_flag_counts"])
            self.assertEqual(report["synchronized_context"]["ordinary_flag_counts"]["PacketOrderO"], 1)
            self.assertTrue(report["context_inputs_match"])
            source.write_text(source.read_text() + "2040000000\t1\tsetup\tGRIM_FLAG\tcheck=Timer\n")
            self.assertFalse(collector.matrix(root, root)["context_inputs_match"])

    def test_lifecycle_is_authoritative_and_control_order_flags_fail(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            report = root / "matrix"
            report.mkdir()
            (report / "run-server.log").write_text("PCHECK POSITIVE-CONTROL\nPearlCheck failed BadPacketsD (x1)\n")
            (report / "run-lifecycle-server.log").write_text(
                "PearlCheck failed Timer (x1)\n"
                "PCHECK POSITIVE-CONTROL\n"
                "PearlCheck failed BadPacketsD (x1)\n"
                "PearlCheck failed PacketOrderO* (x1) type=PONG\n"
                "PCHECK CONTROL-END\n"
                "PearlCheck failed BadPacketsR (x1)\n")
            result = collector.matrix(report, root)
            self.assertEqual(result["log_source"], "run-lifecycle-server.log")
            self.assertEqual(result["ordinary_retained_flag_counts"], {"Timer": 1, "BadPacketsR": 1})
            self.assertEqual([row["check"] for row in result["unexpected_control_flags"]], ["PacketOrderO*"])
            self.assertEqual(len(result["all_retained_flags"]), 4)

    def test_shutdown_flags_outside_game_report_remain_acceptance_failures(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            report = root / "candidate"
            report.mkdir()
            game = "PCHECK START manual-baseline\nPCHECK POSITIVE-CONTROL\nPearlCheck failed BadPacketsD (x1)\n"
            (report / "run-server.log").write_text(game)
            master = root / "server-final.log"
            master.write_text("PearlCheck failed Timer (x1)\n" + game + "PearlCheck failed TimerLimit (x1)\n")
            result = collector.session_audit(master, [{"path": "candidate"}], root, ["candidate"])
            self.assertTrue(result["candidate_reports_located"])
            self.assertEqual([row["check"] for row in result["candidate_flags_outside_report_slices"]], ["Timer", "TimerLimit"])

    def test_observer_flags_from_other_runs_do_not_inherit_reused_trial_names(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "hotbar-delay-3-packets.tsv").write_text(
                "ordinal\tclient_tick\twire_tick\tnanoseconds\tpacket\tdetails\n")
            (root / "hotbar-delay-3-projectiles.json").write_text(json.dumps({"start_nanos": 100, "end_nanos": 200}))
            observer = root / "events.tsv"
            observer.write_text(
                "nanos\tserver_tick\twindow\tevent\tdetails\n"
                "50\t1\thotbar-delay-3\tGRIM_FLAG\tcheck=Timer\n"
                "150\t2\thotbar-delay-3\tGRIM_FLAG\tcheck=TimerLimit\n"
                "151\t2\thotbar-delay-3\tRECEIVE_MOVE\twire_tick=2\n"
                "250\t3\thotbar-delay-3\tGRIM_FLAG\tcheck=Timer\n")
            result = evidence.analyze(root, observer)
            self.assertEqual([row["measured_trial"] for row in result["violation_context"]], [[], ["hotbar-delay-3"], []])
            self.assertEqual(result["violation_context"][1]["following_300ms"][0]["event"], "RECEIVE_MOVE")

    def test_collector_retains_setup_and_unrelated_control_flags(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            report = root / "matrix"
            report.mkdir()
            (report / "run-server.log").write_text(
                "PearlCheck failed TimerLimit (x1)\n"
                "PCHECK START latency-manual-delay-3\n"
                "PearlCheck failed Timer (x1)\n"
                "PCHECK POSITIVE-CONTROL\n"
                "PearlCheck failed BadPacketsD (x1)\n"
                "PearlCheck failed TimerLimit (x2)\n")
            (report / "checks.txt").write_text("OBSERVED: latency-manual-delay-3: 1 Grim violation line(s)\n")
            (report / "tested-artifacts.txt").write_text("Algorithm : SHA256\nHash : " + "A" * 64 + "\nPath : candidate.exe\n")
            result = collector.matrix(report, root)
            self.assertEqual(result["ordinary_retained_flag_counts"], {"TimerLimit": 1, "Timer": 1})
            self.assertEqual([row["check"] for row in result["unexpected_control_flags"]], ["TimerLimit"])
            self.assertEqual(result["baseline_trials"], 1)
            self.assertEqual(result["sampled_module_flags"], 0)
            self.assertEqual(len(result["all_retained_flags"]), 4)
            self.assertEqual(result["tested_executable_sha256"], ["a" * 64])

    def test_stress_vanilla_flags_count_as_baseline_and_late_flags_remain(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "checks.txt").write_text(
                "OBSERVED: latency-manual-delay-3: expected server uses=1/1, matched=true\n"
                "OBSERVED: latency-manual-delay-3: 1 Grim violation line(s)\n"
                "OBSERVED: latency-hotbar-delay-3: expected server uses=1/1, matched=true\n"
                "OBSERVED: latency-hotbar-delay-3: 0 Grim violation line(s)\n")
            (root / "latency-manual-delay-3-server.txt").write_text("PearlCheck failed Timer (x1)\n")
            (root / "latency-hotbar-delay-3-server.txt").write_text("PearlCheck failed TimerLimit (x1)\n")
            (root / "result.txt").write_text("FLAGS_OBSERVED")
            result = summary.summarize(root)
            self.assertEqual(result["baseline_flags"], 1)
            self.assertEqual(result["baseline_trials"], 1)
            self.assertEqual(result["module_flags"], 0)
            self.assertEqual(result["retained_excerpt_module_flags"], 1)

    def test_late_setup_baseline_and_control_flags_remain_separate(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "run-server.log").write_text(
                "[12:00:00] PearlCheck failed TimerLimit (x1)\n"
                "[12:00:01] PCHECK START manual-baseline\n"
                "[12:00:01] PearlCheck failed Timer (x1)\n"
                "[12:00:02] PCHECK START hotbar-delay-1\n"
                "[12:00:02] PearlCheck failed Simulation (x1)\n"
                "[12:00:03] PCHECK END hotbar-delay-1\n"
                "[12:00:03] PearlCheck failed TimerLimit (x2)\n"
                "[12:00:04] PCHECK POSITIVE-CONTROL\n"
                "[12:00:04] PearlCheck failed BadPacketsD (x1)\n")
            result = evidence.analyze(root)
            self.assertEqual(len(result["all_flags"]), 5)
            self.assertEqual(result["all_flags"][0]["window"], "setup")
            self.assertEqual(result["all_flags"][1]["window"], "manual-baseline:start")
            self.assertEqual(result["all_flags"][3]["window"], "hotbar-delay-1:end")
            self.assertEqual(result["all_flags"][4]["window"], "positive-control:positive-control")

    def test_packet_counts_preserve_multiple_moves_and_flushes(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "test-packets.tsv").write_text(
                "ordinal\tclient_tick\twire_tick\tnanoseconds\tpacket\tdetails\n"
                "1\t1\t0\t100000000\tMOVE\tx=1\n"
                "2\t1\t0\t100100000\tMOVE\tx=2\n"
                "3\t1\t0\t100200000\tTICK_END\t\n"
                "4\t1\t1\t100300000\tFLUSH\t\n"
                "5\t2\t1\t150200000\tTICK_END\t\n")
            trial = evidence.analyze(root)["trials"]["test"]
            self.assertEqual(trial["multiple_movement_frames"], {"0": 2})
            self.assertEqual(trial["packet_counts"]["FLUSH"], 1)
            self.assertEqual(trial["tick_end_gaps_ms"]["max"], 50)


if __name__ == "__main__":
    unittest.main()
