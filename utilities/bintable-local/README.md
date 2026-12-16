# Local BIN table (Azurite)

Runs the BIN table endpoints locally without touching Azure: the table lives in an Azurite emulator.

1. Start Azurite: `npx azurite --silent --location /tmp/azurite` (or the Docker image).
2. Seed the DEV table, create the backup container `bin-table-backups` and write sample Excel files:
   `python3 -m venv /tmp/bintable-venv && /tmp/bintable-venv/bin/pip install azure-data-tables azure-storage-blob openpyxl`
   `/tmp/bintable-venv/bin/python utilities/bintable-local/seed_azurite.py --out /tmp/bintable-samples`
3. Start the backend with profile `local` and these variables: `BIN_TABLE_ENVIRONMENT=DEV`,
   `BIN_TABLE_STORAGE_CONNECTION_STRING=<Azurite development connection string with the table and blob endpoints>`,
   `API_CONFIG_CACHE_SUBSCRIPTION_KEY=local`.

The samples cover: a valid file, an overlap with the table, a duplicated BIN in the file, a numeric ABI.

The writes (add, migrate, restore, manual changes) work on Azurite too: the backups end up in the
`bin-table-backups` container, so the seed script must have run before the first apply.
