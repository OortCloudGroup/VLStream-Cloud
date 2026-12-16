import json
from pathlib import Path
import tempfile
import unittest

from provision_compute import provision, render


class ProvisionTests(unittest.TestCase):
    def setUp(self):
        self.clients = [
            dict(environment_id="central", app_id="original", tenant_id="A", secret_key="b"*40),
            dict(environment_id="single", gateway_app_id="web", app_id="vm", tenant_id="A", secret_key="a"*40)]
        self.env = dict(APAAS_COMPUTE_EXECUTIONCLIENTSJSON=json.dumps(self.clients),
                        APAAS_COMPUTE_LEASECOORDINATIONENABLED="true", VLS_MANAGED_ENVIRONMENT="single",
                        VLS_RESOURCE_TENANT="A", VLS_MODEL_HUB_APP_ID="web")

    def test_only_approved_client_survives_repeated_release(self):
        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder)
            for _ in range(2):
                provision(self.env, target)
            path = target / "vls-managed.yml"
            expected = {"execution-app-id": "vm", "execution-secret": "a"*40}
            self.assertEqual(json.loads(path.read_text()), {"vlstream": {"compute": {"catalog": expected}}})
            path.write_text("previous managed settings")
            with self.assertRaises(ValueError):
                provision(self.env, target)
            self.assertEqual(path.read_text(), "previous managed settings")

    def test_wrong_gateway_tenant_environment_and_duplicate_rejected(self):
        for k, v in [("VLS_MANAGED_ENVIRONMENT", "central"), ("VLS_MANAGED_ENVIRONMENT", "other"),
                     ("VLS_RESOURCE_TENANT", "B"), ("VLS_MODEL_HUB_APP_ID", "other"),
                     ("APAAS_COMPUTE_LEASECOORDINATIONENABLED", "false"),
                     ("APAAS_COMPUTE_EXECUTIONCLIENTSJSON", json.dumps(self.clients * 2))]:
            with self.assertRaises(ValueError):
                render(dict(self.env, **{k: v}))
