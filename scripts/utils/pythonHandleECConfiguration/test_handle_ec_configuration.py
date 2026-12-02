import unittest
from datetime import date
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch

import pandas as pd

import handle_ec_configuration as config


class RetryTest(unittest.TestCase):
    def test_retry_resumes_from_failed_step_across_reports(self):
        row = pd.Series({
            config.COL_AZIONE: config.ACTIONS["E"],
            config.COL_CODICE_FISCALE: "12345678901",
            config.COL_RAGIONE_SOCIALE: "Ente Test",
            config.COL_STAZIONE: "STAZIONE_TEST",
            config.COL_IBAN: "IT60X0542811101000000123456",
        })
        cf = row[config.COL_CODICE_FISCALE]
        urls = [
            config.URL_CREATE_CI,
            config.URL_CREATE_CI_STATION.format(creditorinstitutioncode=cf),
            config.URL_CREATE_IBAN.format(creditorinstitutioncode=cf),
        ]
        success = Mock(status_code=201)
        failure = Mock(status_code=400)
        failure.json.return_value = {"detail": "Errore simulato"}

        with TemporaryDirectory() as temp, patch.object(config.time, "sleep"), \
                patch.object(config.requests, "post") as post:
            report = Path(temp) / "report.xlsx"
            for responses, expected_urls, expected_status in (
                ([success, failure], urls[:2], "KO"),
                ([success, failure], urls[1:], "KO"),
                ([success], urls[2:], "OK"),
            ):
                post.reset_mock()
                post.side_effect = responses
                status, reason, detail = config.process_row(row)
                self.assertEqual(status, expected_status)
                self.assertEqual([call.args[0] for call in post.call_args_list], expected_urls)
                row[config.COL_ESITO] = status
                row[config.COL_MOTIVAZIONE] = reason
                row[config.COL_DETTAGLIO] = detail
                config.write_report(row.to_frame().T, report)
                row = config.load_excel(report).iloc[0].copy()

            self.assertIn("Ente: OK", detail)
            self.assertIn("Stazione: OK", detail)
            self.assertIn("IBAN: OK", detail)

    def test_retry_with_changed_action_does_not_make_api_calls(self):
        row = pd.Series({
            config.COL_AZIONE: config.ACTIONS["D"],
            config.COL_ESITO: "KO",
            config.COL_MOTIVAZIONE: "[C - Aggiornamento Stazione / Stazione] errore",
            config.COL_DETTAGLIO: "Stazione: KO",
        })
        with patch.object(config.requests, "post") as post:
            status, reason, _ = config.process_row(row)
        self.assertEqual(status, "KO")
        self.assertIn("svuotare Esito", reason)
        post.assert_not_called()


class CreateIbanTest(unittest.TestCase):
    def test_existing_iban_is_successful_without_retry(self):
        row = pd.Series({
            config.COL_AZIONE: config.ACTIONS["F"],
            config.COL_CODICE_FISCALE: "12345678901",
            config.COL_IBAN: "IT60X0542811101000000123456",
        })
        with patch.object(config.time, "sleep"), \
                patch.object(config.requests, "post", return_value=Mock(status_code=409)) as post:
            self.assertEqual(
                config.process_row(row),
                ("OK", "", "IBAN: OK (IBAN già registrato per l'ente)"),
            )
            post.assert_called_once()

    def test_default_due_date_is_2099_and_explicit_date_takes_precedence(self):
        for value, expected in ((None, "2099-12-31"), ("2035-06-30", "2035-06-30")):
            with self.subTest(due_date=value), patch.object(config, "date", wraps=date) as today, \
                    patch.object(config.requests, "post", return_value=Mock(status_code=201)) as post:
                today.today.return_value = date(2026, 12, 1)
                row = pd.Series({
                    config.COL_CODICE_FISCALE: "12345678901",
                    config.COL_IBAN: "IT60X0542811101000000123456",
                    config.COL_IBAN_DUE_DATE: value,
                })
                self.assertEqual(config.action_create_iban(row), "IBAN registrato")
                payload = post.call_args.kwargs["json"]
                self.assertEqual(payload["due_date"], f"{expected}T00:00:00.000Z")
                self.assertEqual(payload["validity_date"], "2026-12-02T00:00:00.000Z")


class CreateStationTest(unittest.TestCase):
    def setUp(self):
        self.row = pd.Series({
            config.COL_CODICE_FISCALE: "12345678901",
            config.COL_STAZIONE: "STAZIONE_TEST",
        })
        self.conflict = Mock(status_code=409)
        self.conflict.json.return_value = {
            "title": "Bad Relation info",
            "detail": "SegregationCode already exists",
        }

    def test_segregation_conflicts_increment_code_and_each_row_restarts_at_zero(self):
        row = self.row.copy()
        row[config.COL_APPLICATION_CODE] = "12"
        with patch.object(config.time, "sleep") as sleep, patch.object(config.requests, "post") as post:
            post.side_effect = [self.conflict, self.conflict, Mock(status_code=201)]
            self.assertEqual(config.action_create_ci_station(row), "relazione con STAZIONE_TEST creata")
            payloads = [call.kwargs["json"] for call in post.call_args_list]
            self.assertEqual([payload["segregation_code"] for payload in payloads], [0, 1, 2])
            for call in post.call_args_list:
                self.assertEqual(
                    call.args[0], config.BASE_URL + "/creditorinstitutions/12345678901/stations"
                )
                self.assertEqual(call.kwargs["json"]["application_code"], 12)
                self.assertEqual(call.kwargs["json"]["station_code"], "STAZIONE_TEST")
                self.assertEqual(call.kwargs["json"]["aux_digit"], 3)
            self.assertEqual(sleep.call_count, 2)
            post.reset_mock()
            post.side_effect = [Mock(status_code=201)]
            config.action_create_ci_station(row)
            self.assertEqual(post.call_args.kwargs["json"]["segregation_code"], 0)

    def test_last_segregation_code_is_45_and_exhaustion_is_an_error(self):
        for available in (True, False):
            with self.subTest(code_45_available=available), patch.object(config.time, "sleep") as sleep, \
                    patch.object(config.requests, "post") as post:
                post.side_effect = [self.conflict] * 45 + [
                    Mock(status_code=201) if available else self.conflict
                ]
                if available:
                    self.assertEqual(
                        config.action_create_ci_station(self.row), "relazione con STAZIONE_TEST creata"
                    )
                else:
                    with self.assertRaisesRegex(
                        config.StepError, "Codici Segregazione da 00 a 45 esauriti: HTTP 409"
                    ):
                        config.action_create_ci_station(self.row)
                self.assertEqual(
                    [call.kwargs["json"]["segregation_code"] for call in post.call_args_list],
                    list(range(46)),
                )
                self.assertEqual(sleep.call_count, 45)

    def test_unrelated_http_errors_are_not_retried_or_treated_as_existing_relations(self):
        for status, detail in (
            (400, "SegregationCode already exists"),
            (401, "Unauthorized"),
            (403, "Forbidden"),
            (500, "Internal Server Error"),
            (409, "ApplicationCode already exists"),
        ):
            with self.subTest(status=status, detail=detail), patch.object(config.time, "sleep") as sleep, \
                    patch.object(config.requests, "post") as post:
                post.return_value.status_code = status
                post.return_value.json.return_value = {"detail": detail}
                with self.assertRaisesRegex(config.StepError, f"HTTP {status} - {detail}"):
                    config.action_create_ci_station(self.row)
                post.assert_called_once()
                sleep.assert_not_called()

    def test_existing_relation_is_successful_without_retry(self):
        with patch.object(config.time, "sleep") as sleep, patch.object(config.requests, "post") as post:
            post.return_value.status_code = 409
            post.return_value.json.return_value = {
                "detail": "Relation Station-CI between Creditor Institution with code 12345678901 "
                          "and Station with code STAZIONE_TEST already exists",
            }
            self.assertEqual(
                config.action_create_ci_station(self.row), "relazione con STAZIONE_TEST già presente"
            )
            post.assert_called_once()
            sleep.assert_not_called()


class DeleteTest(unittest.TestCase):
    def setUp(self):
        self.row = pd.Series({
            config.COL_CODICE_FISCALE: "1234567890",
            config.COL_IBAN: "it60 x0542811101000000123456",
            config.COL_STAZIONE: "STAZIONE/TEST",
        })

    def test_delete_requests_use_encoded_paths_and_no_body(self):
        cases = (
            (config.action_delete_iban,
             "/creditorinstitutions/01234567890/ibans/IT60X0542811101000000123456",
             "IBAN cancellato"),
            (config.action_delete_ci_station,
             "/creditorinstitutions/01234567890/stations/STAZIONE%2FTEST",
             "relazione con STAZIONE/TEST cancellata"),
            (config.action_delete_ci,
             "/creditorinstitutions/01234567890",
             "ente cancellato"),
        )
        for handler, path, expected in cases:
            with self.subTest(handler=handler.__name__), \
                    patch.object(config.requests, "delete", return_value=Mock(status_code=200)) as delete:
                self.assertEqual(handler(self.row), expected)
                delete.assert_called_once_with(
                    config.BASE_URL + path,
                    headers=config.HEADERS_AUTH,
                    verify=config.VERIFY_SSL,
                    timeout=config.REQUEST_TIMEOUT,
                )

    def test_delete_requires_fiscal_code_and_resource_identifier(self):
        cases = (
            (config.action_delete_iban, config.COL_CODICE_FISCALE, "Codice Fiscale mancante"),
            (config.action_delete_ci_station, config.COL_CODICE_FISCALE, "Codice Fiscale mancante"),
            (config.action_delete_ci, config.COL_CODICE_FISCALE, "Codice Fiscale mancante"),
            (config.action_delete_iban, config.COL_IBAN, "IBAN mancante"),
            (config.action_delete_ci_station, config.COL_STAZIONE, "Stazione mancante"),
        )
        for handler, column, message in cases:
            for value in (None, ""):
                with self.subTest(handler=handler.__name__, column=column, value=value), \
                        patch.object(config.requests, "delete") as delete:
                    row = self.row.copy()
                    row[column] = value
                    with self.assertRaisesRegex(config.StepError, message):
                        handler(row)
                    delete.assert_not_called()

    def test_delete_http_errors_are_not_treated_as_success(self):
        for handler in (
            config.action_delete_iban,
            config.action_delete_ci_station,
            config.action_delete_ci,
        ):
            for status in (400, 409, 500):
                with self.subTest(handler=handler.__name__, status=status), \
                        patch.object(config.requests, "delete") as delete:
                    delete.return_value.status_code = status
                    delete.return_value.json.return_value = {"detail": "Errore simulato"}
                    with self.assertRaisesRegex(
                        config.StepError, f"HTTP {status} - Errore simulato"
                    ):
                        handler(self.row)

    def test_missing_resources_are_successful_without_retry(self):
        for handler, expected in (
            (config.action_delete_iban, "IBAN non trovato"),
            (config.action_delete_ci_station, "relazione con STAZIONE/TEST non trovata"),
            (config.action_delete_ci, "ente non trovato"),
        ):
            with self.subTest(handler=handler.__name__), \
                    patch.object(config.requests, "delete", return_value=Mock(status_code=404)) as delete:
                self.assertEqual(handler(self.row), expected)
                delete.assert_called_once()

    def test_individual_delete_actions_and_no_action(self):
        cases = (
            ("H", "/creditorinstitutions/01234567890/ibans/IT60X0542811101000000123456"),
            ("I", "/creditorinstitutions/01234567890/stations/STAZIONE%2FTEST"),
            ("A", None),
        )
        for code, path in cases:
            with self.subTest(action=code), patch.object(config.time, "sleep"), \
                    patch.object(config.requests, "post") as post, \
                    patch.object(config.requests, "get") as get, \
                    patch.object(config.requests, "delete", return_value=Mock(status_code=200)) as delete:
                row = self.row.copy()
                row[config.COL_AZIONE] = config.ACTIONS[code]
                status, reason, _ = config.process_row(row)
                self.assertEqual((status, reason), ("OK", ""))
                if path is None:
                    delete.assert_not_called()
                else:
                    delete.assert_called_once()
                    self.assertEqual(delete.call_args.args[0], config.BASE_URL + path)
                post.assert_not_called()
                get.assert_not_called()

    def test_delete_ci_stops_on_error_and_resumes_across_reports(self):
        row = pd.Series({
            config.COL_CODICE_FISCALE: "1234567890",
            config.COL_AZIONE: config.ACTIONS["G"],
        })
        base = config.BASE_URL + "/creditorinstitutions/01234567890"
        events = [
            ("get", base + "/ibans/list?page=0"),
            ("delete", base + "/ibans/IT60X0542811101000000123456"),
            ("get", base + "/encodings"),
            ("delete", base + "/encodings/MOCK%2FENC"),
            ("get", base + "/stations"),
            ("delete", base + "/stations/STAZIONE%2FTEST"),
            ("delete", base),
        ]
        lists = [
            Mock(status_code=200, json=Mock(return_value={
                "ibans_enhanced": [{"iban": "IT60X0542811101000000123456"}],
            })),
            Mock(status_code=200, json=Mock(return_value={
                "encodings": [{"encoding_code": "MOCK/ENC"}],
            })),
            Mock(status_code=200, json=Mock(return_value={
                "stations": [{"station_code": "STAZIONE/TEST"}],
            })),
        ]
        success = Mock(status_code=200)
        failure = Mock(status_code=400)
        failure.json.return_value = {"detail": "Errore simulato"}

        with TemporaryDirectory() as temp, patch.object(config.time, "sleep"), \
                patch.object(config.requests, "post") as post, \
                patch.object(config.requests, "get") as get, \
                patch.object(config.requests, "delete") as delete:
            http = Mock()
            http.attach_mock(get, "get")
            http.attach_mock(delete, "delete")
            report = Path(temp) / "report.xlsx"
            for get_responses, responses, expected_events, expected_status, expected_detail in (
                (lists[:2], [success, failure], events[:4], "KO",
                 "IBAN: OK (Tutti gli IBAN cancellati) | Codifica: KO | non eseguite: Stazione, Ente"),
                (lists[1:], [success, failure], events[2:6], "KO",
                 "IBAN: OK (Tutti gli IBAN cancellati) | Codifica: OK (Tutte le codifiche cancellate)"
                 " | Stazione: KO | non eseguite: Ente"),
                (lists[2:], [success, failure], events[4:], "KO",
                 "IBAN: OK (Tutti gli IBAN cancellati) | Codifica: OK (Tutte le codifiche cancellate)"
                 " | Stazione: OK (Tutte le stazioni cancellate) | Ente: KO"),
                ([], [success], events[6:], "OK",
                 "IBAN: OK (Tutti gli IBAN cancellati) | Codifica: OK (Tutte le codifiche cancellate)"
                 " | Stazione: OK (Tutte le stazioni cancellate) | Ente: OK (ente cancellato)"),
            ):
                with self.subTest(expected_status=expected_status, expected_events=expected_events):
                    http.reset_mock()
                    get.side_effect = get_responses
                    delete.side_effect = responses
                    status, reason, detail = config.process_row(row)
                    self.assertEqual(status, expected_status)
                    self.assertEqual(detail, expected_detail)
                    self.assertEqual(
                        [(call[0], call.args[0]) for call in http.mock_calls], expected_events
                    )
                    if status == "KO":
                        self.assertIn("HTTP 400 - Errore simulato", reason)
                    else:
                        self.assertEqual(reason, "")
                    row[config.COL_ESITO] = status
                    row[config.COL_MOTIVAZIONE] = reason
                    row[config.COL_DETTAGLIO] = detail
                    config.write_report(row.to_frame().T, report)
                    row = config.load_excel(report).iloc[0].copy()
            post.assert_not_called()


class DeleteAllTest(unittest.TestCase):
    def setUp(self):
        self.row = pd.Series({config.COL_CODICE_FISCALE: "1234567890"})
        self.base = config.BASE_URL + "/creditorinstitutions/01234567890"
        self.cases = (
            (config.action_delete_all_ibans, "/ibans/list?page=0", "ibans_enhanced", "iban",
             "/ibans/", "Tutti gli IBAN cancellati"),
            (config.action_delete_all_encodings, "/encodings", "encodings", "encoding_code",
             "/encodings/", "Tutte le codifiche cancellate"),
            (config.action_delete_all_ci_stations, "/stations", "stations", "station_code",
             "/stations/", "Tutte le stazioni cancellate"),
        )

    def test_lists_are_fetched_and_every_resource_is_deleted_with_encoded_identifier(self):
        for handler, list_path, key, field, delete_path, expected in self.cases:
            with self.subTest(handler=handler.__name__), patch.object(config.requests, "get") as get, \
                    patch.object(config.requests, "delete", return_value=Mock(status_code=200)) as delete:
                get.return_value.status_code = 200
                get.return_value.json.return_value = {key: [{field: "MOCK/01"}, {field: "MOCK 02"}]}
                self.assertEqual(handler(self.row), expected)
                get.assert_called_once_with(
                    self.base + list_path, headers=config.HEADERS_AUTH,
                    verify=config.VERIFY_SSL, timeout=config.REQUEST_TIMEOUT,
                )
                self.assertEqual(
                    [call.args[0] for call in delete.call_args_list],
                    [self.base + delete_path + "MOCK%2F01", self.base + delete_path + "MOCK%2002"],
                )
                for call in delete.call_args_list:
                    self.assertEqual(call.kwargs, {
                        "headers": config.HEADERS_AUTH,
                        "verify": config.VERIFY_SSL,
                        "timeout": config.REQUEST_TIMEOUT,
                    })

    def test_empty_lists_do_not_issue_deletes(self):
        for handler, _, key, _, _, expected in self.cases:
            with self.subTest(handler=handler.__name__), patch.object(config.requests, "get") as get, \
                    patch.object(config.requests, "delete") as delete:
                get.return_value.status_code = 200
                get.return_value.json.return_value = {key: []}
                self.assertEqual(handler(self.row), expected)
                delete.assert_not_called()

    def test_get_errors_stop_before_deleting(self):
        for handler, _, _, _, _, _ in self.cases:
            with self.subTest(handler=handler.__name__), patch.object(config.requests, "get") as get, \
                    patch.object(config.requests, "delete") as delete:
                get.return_value.status_code = 401
                get.return_value.json.return_value = {"detail": "Unauthorized"}
                with self.assertRaisesRegex(config.StepError, "HTTP 401 - Unauthorized"):
                    handler(self.row)
                get.assert_called_once()
                delete.assert_not_called()

    def test_delete_errors_stop_before_the_next_resource_including_404(self):
        for handler, _, key, field, _, _ in self.cases:
            for status in (404, 500):
                with self.subTest(handler=handler.__name__, status=status), \
                        patch.object(config.requests, "get") as get, \
                        patch.object(config.requests, "delete") as delete:
                    get.return_value.status_code = 200
                    get.return_value.json.return_value = {key: [{field: "MOCK01"}, {field: "MOCK02"}]}
                    delete.return_value.status_code = status
                    delete.return_value.json.return_value = {"detail": "Errore simulato"}
                    with self.assertRaisesRegex(config.StepError, f"HTTP {status} - Errore simulato"):
                        handler(self.row)
                    delete.assert_called_once()
                    self.assertTrue(delete.call_args.args[0].endswith("/MOCK01"))

    def test_missing_fiscal_code_does_not_issue_requests(self):
        for handler, _, _, _, _, _ in self.cases:
            with self.subTest(handler=handler.__name__), patch.object(config.requests, "get") as get, \
                    patch.object(config.requests, "delete") as delete:
                with self.assertRaisesRegex(config.StepError, "Codice Fiscale mancante"):
                    handler(pd.Series({config.COL_CODICE_FISCALE: None}))
                get.assert_not_called()
                delete.assert_not_called()


class ActionDispatchTest(unittest.TestCase):
    def test_action_descriptions_dispatch_to_the_updated_sequence(self):
        base = config.BASE_URL + "/creditorinstitutions/12345678901"
        cases = (
            ("A", "Nessuna azione", []),
            ("B", "Aggiornamento IBAN", [("post", base + "/ibans")]),
            ("C", "Aggiornamento Stazione", [("post", base + "/stations")]),
            ("D", "Aggiornamento IBAN e Stazione",
             [("post", base + "/stations"), ("post", base + "/ibans")]),
            ("E", "Nuovo Censimento Ente e IBAN",
             [("post", config.BASE_URL + "/creditorinstitutions"),
              ("post", base + "/stations"), ("post", base + "/ibans")]),
            ("F", "Nuovo Censimento IBAN", [("post", base + "/ibans")]),
            ("G", "Cancellazione Ente",
             [("get", base + "/ibans/list?page=0"), ("get", base + "/encodings"),
              ("get", base + "/stations"), ("delete", base)]),
            ("H", "Cancellazione IBAN", [("delete", base + "/ibans/IT60X0542811101000000123456")]),
            ("I", "Cancellazione Stazione", [("delete", base + "/stations/STAZIONE_TEST")]),
        )
        for code, description, expected_calls in cases:
            with self.subTest(action=code), patch.object(config.time, "sleep"), \
                    patch.object(config.requests, "post", return_value=Mock(status_code=201)) as post, \
                    patch.object(config.requests, "delete", return_value=Mock(status_code=200)) as delete, \
                    patch.object(config.requests, "get") as get:
                get.return_value.status_code = 200
                get.return_value.json.return_value = {
                    "ibans_enhanced": [], "encodings": [], "stations": [],
                }
                http = Mock()
                for name, method in (("get", get), ("post", post), ("delete", delete)):
                    http.attach_mock(method, name)
                row = pd.Series({
                    config.COL_AZIONE: description,
                    config.COL_CODICE_FISCALE: "12345678901",
                    config.COL_RAGIONE_SOCIALE: "Ente Test",
                    config.COL_IBAN: "IT60X0542811101000000123456",
                    config.COL_STAZIONE: "STAZIONE_TEST",
                })
                self.assertEqual(config.parse_action(description), code)
                self.assertEqual(config.process_row(row)[:2], ("OK", ""))
                self.assertEqual(
                    [(call[0], call.args[0]) for call in http.mock_calls
                     if call[0] in ("get", "post", "delete")],
                    expected_calls,
                )

    def test_blank_action_defaults_to_no_action_without_requests_or_required_fields(self):
        for action in (None, "", "   "):
            with self.subTest(action=action), patch.object(config.requests, "get") as get, \
                    patch.object(config.requests, "post") as post, \
                    patch.object(config.requests, "delete") as delete:
                self.assertEqual(
                    config.process_row(pd.Series({config.COL_AZIONE: action})),
                    ("OK", "", "A: Nessuna azione"),
                )
                get.assert_not_called()
                post.assert_not_called()
                delete.assert_not_called()


class DuplicateTest(unittest.TestCase):
    def test_duplicates_are_reported_and_do_not_call_the_api(self):
        rows = pd.DataFrame([
            {config.COL_CODICE_FISCALE: "1234567890", config.COL_AZIONE: config.ACTIONS["C"]},
            {config.COL_CODICE_FISCALE: "01234567890", config.COL_AZIONE: config.ACTIONS["C"]},
            {config.COL_CODICE_FISCALE: "12345678901", config.COL_AZIONE: config.ACTIONS["C"]},
            {config.COL_CODICE_FISCALE: "", config.COL_AZIONE: config.ACTIONS["C"]},
            {config.COL_CODICE_FISCALE: "", config.COL_AZIONE: config.ACTIONS["C"]},
        ])
        with TemporaryDirectory() as temp, patch.object(config, "load_excel", return_value=rows), \
                patch.object(config, "REPORT_PATH", Path(temp) / "report.xlsx"), \
                patch.object(config, "process_row", side_effect=[("KO", "errore", "")] * 4) as process:
            config.main()
            self.assertEqual(process.call_count, 4)
            report = pd.read_excel(Path(temp) / "report.xlsx", sheet_name="Report")
            self.assertEqual(report.loc[1, config.COL_ESITO], "KO")
            self.assertEqual(report.loc[1, config.COL_MOTIVAZIONE], "Ente Duplicato nel file")
            self.assertEqual(report.loc[0, config.COL_MOTIVAZIONE], "errore")
            self.assertEqual(report.loc[2, config.COL_MOTIVAZIONE], "errore")
            self.assertEqual(report.loc[4, config.COL_MOTIVAZIONE], "errore")

    def test_duplicate_of_previous_ok_does_not_run_on_retry(self):
        rows = pd.DataFrame([
            {config.COL_CODICE_FISCALE: "12345678901", config.COL_AZIONE: config.ACTIONS["C"],
             config.COL_ESITO: "OK", config.COL_DETTAGLIO: "Stazione: OK (creata)"},
            {config.COL_CODICE_FISCALE: "12345678901", config.COL_AZIONE: config.ACTIONS["C"],
             config.COL_ESITO: "KO"},
        ])
        with TemporaryDirectory() as temp, patch.object(config, "load_excel", return_value=rows), \
                patch.object(config, "REPORT_PATH", Path(temp) / "report.xlsx"), \
                patch.object(config, "process_row") as process:
            config.main()
            process.assert_not_called()
            report = pd.read_excel(Path(temp) / "report.xlsx", sheet_name="Report")
            self.assertEqual(report.loc[0, config.COL_ESITO], "OK")
            self.assertEqual(report.loc[1, config.COL_MOTIVAZIONE], "Ente Duplicato nel file")

    def test_duplicate_preserves_retry_checkpoint(self):
        reason = "[E - Nuovo Censimento Ente e IBAN / Stazione] errore"
        detail = "Ente: OK (creato) | Stazione: KO | non eseguite: IBAN"
        rows = pd.DataFrame([
            {config.COL_CODICE_FISCALE: "12345678901", config.COL_AZIONE: config.ACTIONS["E"],
             config.COL_ESITO: "OK"},
            {config.COL_CODICE_FISCALE: "12345678901", config.COL_AZIONE: config.ACTIONS["E"],
             config.COL_ESITO: "KO", config.COL_MOTIVAZIONE: reason, config.COL_DETTAGLIO: detail,
             config.COL_STAZIONE: "STAZIONE_TEST", config.COL_IBAN: "IT60X0542811101000000123456"},
        ])
        with TemporaryDirectory() as temp, patch.object(config, "load_excel", return_value=rows), \
                patch.object(config, "REPORT_PATH", Path(temp) / "report.xlsx"):
            config.main()
            report = pd.read_excel(Path(temp) / "report.xlsx", sheet_name="Report", dtype=str)
            row = report.iloc[1]
            with patch.object(config.requests, "post") as post, patch.object(config.time, "sleep"):
                post.return_value.status_code = 201
                status, _, details = config.process_row(row)
            self.assertEqual(status, "OK")
            self.assertEqual(post.call_count, 2)
            self.assertTrue(post.call_args_list[0].args[0].endswith("/stations"))
            self.assertIn("Ente: OK (creato)", details)


if __name__ == "__main__":
    unittest.main()
