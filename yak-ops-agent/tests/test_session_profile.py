"""Session-level tool profile: creation, persistence and resume."""

from __future__ import annotations

import asyncio
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from agentscope.state import AgentState

from yak_agent.api import server
from yak_agent.service import persistence
from yak_agent.service import session as session_service
from yak_agent.service.errors import ToolConfigurationExceeded
from yak_agent.service.session import SESSIONS, Identity
from yak_agent.tools.validation import ToolConfigurationError


def _identity(persistent: bool = True) -> Identity:
    return Identity(owner="u-1", workspace_id="1", auth=None, persistent=persistent)


def _settings(profile: str = "data-sync") -> SimpleNamespace:
    return SimpleNamespace(profile=profile, llm_context_size=1000)


class CreateSessionProfileTests(unittest.TestCase):
    def setUp(self) -> None:
        self._sessions = dict(SESSIONS)
        SESSIONS.clear()
        self._session_dir = persistence.SESSION_DIR
        self._tmp = tempfile.TemporaryDirectory()
        persistence.SESSION_DIR = Path(self._tmp.name)

    def tearDown(self) -> None:
        SESSIONS.clear()
        SESSIONS.update(self._sessions)
        persistence.SESSION_DIR = self._session_dir
        self._tmp.cleanup()

    def _create(self, profile: str | None, settings=None):
        with (
            patch.object(session_service, "build_agent", return_value=object()) as build,
            patch.object(session_service, "get_memory", return_value=None),
        ):
            session = session_service.create_session(
                "sid", _identity(), settings or _settings(), profile=profile
            )
        return session, build.call_args.kwargs["profile"]

    def test_explicit_profile_is_used_and_stored(self) -> None:
        session, agent_profile = self._create("general")

        self.assertEqual(agent_profile, "general")
        self.assertEqual(session.profile, "general")

    def test_missing_profile_falls_back_to_settings(self) -> None:
        session, agent_profile = self._create(None, _settings("schedule"))

        self.assertEqual(agent_profile, "schedule")
        self.assertEqual(session.profile, "schedule")

    def test_unknown_profile_is_a_configuration_error(self) -> None:
        with (
            patch.object(session_service, "build_agent", side_effect=ToolConfigurationError("bad")),
            patch.object(session_service, "get_memory", return_value=None),
        ):
            with self.assertRaises(ToolConfigurationExceeded):
                session_service.create_session("sid", _identity(), _settings(), profile="nope")
        self.assertNotIn("sid", SESSIONS)


class ProfilePersistenceTests(unittest.TestCase):
    def setUp(self) -> None:
        self._sessions = dict(SESSIONS)
        SESSIONS.clear()
        self._session_dir = persistence.SESSION_DIR
        self._tmp = tempfile.TemporaryDirectory()
        persistence.SESSION_DIR = Path(self._tmp.name)

    def tearDown(self) -> None:
        SESSIONS.clear()
        SESSIONS.update(self._sessions)
        persistence.SESSION_DIR = self._session_dir
        self._tmp.cleanup()

    def test_profile_survives_persist_and_resume(self) -> None:
        with (
            patch.object(session_service, "build_agent", return_value=object()) as build,
            patch.object(session_service, "get_memory", return_value=None),
        ):
            session = session_service.create_session(
                "sid", _identity(), _settings(), profile="general"
            )
        persistence.persist(session)
        self.assertEqual(persistence.read_meta("sid")["profile"], "general")

        persistence.state_path("sid").write_text(
            AgentState(session_id="sid").model_dump_json(), encoding="utf-8"
        )
        SESSIONS.pop("sid", None)

        with (
            patch.object(session_service, "build_agent", return_value=object()) as build,
            patch.object(session_service, "get_memory", return_value=None),
        ):
            restored = session_service.load_session("sid", _identity(), _settings())

        self.assertEqual(build.call_args.kwargs["profile"], "general")
        self.assertEqual(restored.profile, "general")


class SessionProfileEndpointTests(unittest.TestCase):
    def test_create_endpoint_forwards_the_profile(self) -> None:
        settings = _settings()
        identity = _identity()
        with (
            patch.object(server, "_get_settings", return_value=settings),
            patch.object(server, "request_identity", return_value=identity),
            patch.object(server, "create_agent_session", return_value=object()) as create,
            patch.object(server.persistence, "persist"),
        ):
            result = asyncio.run(
                server.create_session(None, server.CreateSessionBody(profile="general"))
            )

        self.assertIn("sessionId", result)
        self.assertEqual(create.call_args.kwargs["profile"], "general")


class SessionProfileHttpTests(unittest.TestCase):
    def setUp(self) -> None:
        from fastapi.testclient import TestClient

        self.client = TestClient(server.app)
        self.settings = _settings()
        self.identity = _identity()

    def test_post_without_body_keeps_the_default(self) -> None:
        with (
            patch.object(server, "_get_settings", return_value=self.settings),
            patch.object(server, "request_identity", return_value=self.identity),
            patch.object(server, "create_agent_session", return_value=object()) as create,
            patch.object(server.persistence, "persist"),
        ):
            response = self.client.post("/agent/sessions")

        self.assertEqual(response.status_code, 200)
        self.assertIsNone(create.call_args.kwargs["profile"])

    def test_post_body_forwards_the_profile(self) -> None:
        with (
            patch.object(server, "_get_settings", return_value=self.settings),
            patch.object(server, "request_identity", return_value=self.identity),
            patch.object(server, "create_agent_session", return_value=object()) as create,
            patch.object(server.persistence, "persist"),
        ):
            response = self.client.post("/agent/sessions", json={"profile": "general"})

        self.assertEqual(response.status_code, 200)
        self.assertEqual(create.call_args.kwargs["profile"], "general")

    def test_unknown_profile_maps_to_422(self) -> None:
        with (
            patch.object(server, "_get_settings", return_value=self.settings),
            patch.object(server, "request_identity", return_value=self.identity),
            patch.object(
                server,
                "create_agent_session",
                side_effect=ToolConfigurationExceeded("unknown profile"),
            ),
        ):
            response = self.client.post("/agent/sessions", json={"profile": "nope"})

        self.assertEqual(response.status_code, 422)


if __name__ == "__main__":
    unittest.main()
