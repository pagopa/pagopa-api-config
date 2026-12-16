"""Seed a local Azurite with a small BIN table and write sample PSP Excel files.

Local development only: the connection string is Azurite's public well-known development account.

    python3 -m venv /tmp/bintable-venv && /tmp/bintable-venv/bin/pip install azure-data-tables azure-storage-blob openpyxl
    /tmp/bintable-venv/bin/python utilities/bintable-local/seed_azurite.py --out /tmp/bintable-samples
"""
import argparse
import pathlib

from azure.data.tables import TableServiceClient
from azure.storage.blob import BlobServiceClient
from openpyxl import Workbook

# Public Azurite development account (not a secret).
AZURITE = (
    "DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;"
    "AccountKey=Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw==;"
    "TableEndpoint=http://127.0.0.1:10002/devstoreaccount1;"
    "BlobEndpoint=http://127.0.0.1:10000/devstoreaccount1;"
)
BACKUP_CONTAINER = "bin-table-backups"  # in the real environments Terraform creates it
TABLE = "pagopadweuafmsaissuerrangetable"  # DEV table, as served by BIN_TABLE_ENVIRONMENT=DEV


def row(bin_, abi, circuit, category="D"):
    pad = 19 - len(bin_)
    return {
        "PartitionKey": bin_, "RowKey": bin_, "ABI": abi, "ISSUER_ID": abi, "CIRCUIT": circuit,
        "LOW_RANGE": bin_ + "0" * pad, "HIGH_RANGE": bin_ + "9" * pad,
        "PRODUCT_CATEGORY": category, "PRODUCT_TYPE": "", "PRODUCT_CODE": "",
    }


def seed():
    service = TableServiceClient.from_connection_string(AZURITE)
    service.create_table_if_not_exists(TABLE)
    client = service.get_table_client(TABLE)
    rows = [row("402360", "36081", "VISA"), row("402361", "36081", "VISA"),
            row("510000", "03069", "MASTERCARD", "C"), row("535500", "03069", "MASTERCARD"),
            row("4929", "05034", "VISA")]  # short BIN: padded to 19 digits when compared
    for entity in rows:
        client.upsert_entity(entity)
    print(f"seeded {len(rows)} rows into {TABLE}")

    # The application never creates the backup container (Terraform does it): do it here for Azurite.
    blobs = BlobServiceClient.from_connection_string(AZURITE)
    if BACKUP_CONTAINER not in [c.name for c in blobs.list_containers()]:
        blobs.create_container(BACKUP_CONTAINER)
    print(f"backup container {BACKUP_CONTAINER} is ready")


def sample(path, rows):
    wb = Workbook()
    ws = wb.active
    ws.append(["BIN", "ABI", "CIRCUIT", "LOW_RANGE", "HIGH_RANGE", "PRODUCT_CATEGORY"])
    for r in rows:
        ws.append(r)
    wb.save(path)


def samples(out):
    out.mkdir(parents=True, exist_ok=True)
    ok = ["402370", "07601", "VISA", "4023700000000000000", "4023709999999999999", "D - Debito"]
    sample(out / "01-valid.xlsx", [ok])
    sample(out / "02-overlap-with-table.xlsx",
           [["402360", "07601", "VISA", "4023600000000000000", "4023609999999999999", "D - Debito"]])
    sample(out / "03-duplicate-bin-in-file.xlsx", [ok, ok])
    sample(out / "04-numeric-abi.xlsx",
           [["402380", 7601, "VISA", "4023800000000000000", "4023809999999999999", "D - Debito"]])
    print(f"samples written to {out}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=pathlib.Path, required=True, help="where to write the sample Excel files")
    seed()
    samples(parser.parse_args().out)
