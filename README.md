# pagoPa Api Config

[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=pagopa_pagopa-api-config&metric=alert_status)](https://sonarcloud.io/dashboard?id=pagopa_pagopa-api-config)

Spring Application exposes Api to manage configuration for EC/PSP on the _Nodo dei Pagamenti_.

- [pagoPa Api Config](#pagopa-api-config)
  - [Api Documentation 📖](#api-documentation-)
  - [Technology Stack](#technology-stack)
  - [Start Project Locally 🚀](#start-project-locally-)
    - [Prerequisites](#prerequisites)
    - [Run docker container](#run-docker-container)
  - [Develop Locally 💻](#develop-locally-)
    - [Prerequisites](#prerequisites-1)
    - [Run the project](#run-the-project)
    - [Spring Profiles](#spring-profiles)
    - [Oracle Docker Container](#oracle-docker-container)
    - [Testing 🧪](#testing-)
      - [Unit testing](#unit-testing)
      - [Integration testing](#integration-testing)
      - [Load testing](#load-testing)
  - [Contributors 👥](#contributors-)
    - [Mainteiners](#mainteiners)

---
## Api Documentation 📖
See the [Swagger 2 here.](https://editor.swagger.io/?url=https://raw.githubusercontent.com/pagopa/pagopa-api-config/main/openapi/swagger.json)

See the [OpenApi 3 here.](https://editor.swagger.io/?url=https://raw.githubusercontent.com/pagopa/pagopa-api-config/main/openapi/openapi.json)

---

## Technology Stack
- Java 11
- Spring Boot
- Spring Web
- Hibernate
- JPA

---

## Start Project Locally 🚀

### Prerequisites
- docker 
- account on dockerhub

> 👀 The docker account is needed to be able to pull the image oracle-db-ee and for which accept the Terms of Service via web. [Open this link](https://hub.docker.com/_/oracle-database-enterprise-edition) and click on "Proceed to Checkout" button. 

Remember to login to the local docker with `docker login` command

### Run docker container
`docker-compose up --build`

🔴 **Don't worry about connection error messages like this `The Network Adapter could not establish the connection`, read the whole paragraph**

If all right, eventually you'll see something like that:
```sh
oracle-db-12c | /u01/app/oracle/diag/rdbms/orclcdb/ORCLCDB/trace/ORCLCDB_vktm_29.trc
flyway        | Flyway Community Edition 7.15.0 by Redgate
flyway        | Database: jdbc:oracle:thin:@oracle-db-12c:1521:ORCLCDB (Oracle 12.2)
flyway        | Successfully validated 3 migrations (execution time 00:00.103s)
flyway        | Current version of schema "NODO4_CFG": 2
flyway        | Schema "NODO4_CFG" is up to date. No migration necessary.
flyway exited with code 0
spring-api-config | 2021-09-14 10:54:29.485  INFO 1 --- [           main] i.p.p.a.config.RetryableDataSource       : try getting connection...
spring-api-config | 2021-09-14 10:54:29.485  INFO 1 --- [           main] com.zaxxer.hikari.HikariDataSource       : HikariPool-1 - Starting...
spring-api-config | 2021-09-14 10:54:29.814  INFO 1 --- [           main] com.zaxxer.hikari.HikariDataSource       : HikariPool-1 - Start completed.
spring-api-config | 2021-09-14 10:54:29.868  INFO 1 --- [           main] org.hibernate.dialect.Dialect            : HHH000400: Using dialect: org.hibernate.dialect.Oracle12cDialect
spring-api-config | 2021-09-14 10:55:01.768  INFO 1 --- [           main] i.p.p.a.config.RetryableDataSource       : try getting connection...
spring-api-config | 2021-09-14 10:55:02.065  INFO 1 --- [           main] i.p.p.a.config.RetryableDataSource       : try getting connection...
spring-api-config | 2021-09-14 10:55:02.125  INFO 1 --- [           main] o.h.e.t.j.p.i.JtaPlatformInitiator       : HHH000490: Using JtaPlatform implementation: [org.hibernate.engine.transaction.jta.platform.internal.NoJtaPlatform]
spring-api-config | 2021-09-14 10:55:02.159  INFO 1 --- [           main] j.LocalContainerEntityManagerFactoryBean : Initialized JPA EntityManagerFactory for persistence unit 'default'
spring-api-config | 2021-09-14 10:55:02.858  WARN 1 --- [           main] JpaBaseConfiguration$JpaWebConfiguration : spring.jpa.open-in-view is enabled by default. Therefore, database queries may be performed during view rendering. Explicitly configure spring.jpa.open-in-view to disable this warning
spring-api-config | 2021-09-14 10:55:03.454  INFO 1 --- [           main] o.s.b.w.embedded.tomcat.TomcatWebServer  : Tomcat started on port(s): 8080 (http) with context path '/apiconfig'
spring-api-config | 2021-09-14 10:55:03.468  INFO 1 --- [           main] it.pagopa.pagopa.apiconfig.ApiConfig     : Started ApiConfig in 99.198 seconds (JVM running for 100.391)
```
> NOTE : you can connect to local instance of `NODO4_CFG` db, for example via `sqlplus` typing `sqlplus NODO4_CFG/NODO4_CFG@localhost:1521/ORCLCDB.localdomain` on a terminal

The `docker-compose` command create 3 containers: 
- `pagopa-api-config` spring application, 
-  Oracle DB with `NODO_CFG` instance
-  and [Flyway](https://flywaydb.org/) to manage db versioning.

The DB container map `/database/volume` directory to store persistent data.
Then flyway updates the DB using the script in `/database/script` directory and the configuration in `/database/conf/flyway.conf`.

Because Oracle container can take a long time to start up, the Spring application tries several times to connect using the annotation `@Retryable` waiting with an increasing delay.
According to [Control startup and shutdown order in Compose](https://docs.docker.com/compose/startup-order/) best practice.
To details see `RetryableDataSource.java` and `RetryableDatabasePostProcessor.java` classes

⚠️ *NB: for this reason you can see some connection error in the application log. After 10 failed attempts the application stops with an error.*

---

## Develop Locally 💻

### Prerequisites
- git
- maven
- jdk-11
- docker

### Run the project
The easiest way to develop locally is start only oracle and flyway containers. 
```
/usr/local/bin/docker-compose up -d oracle
/usr/local/bin/docker-compose up -d flyway
```

Then start the springboot application with this command:

`mvn spring-boot:run -Dspring-boot.run.profiles=local`

Using the spring profile `local`, the Spring application connects to the H2 in-memory DB.  
For access to H2 console, use this url: http://localhost:8080/h2-console/


### Spring Profiles

- **local**: to develop locally using the H2 DB.
- __default__: used in Azure


### Oracle Docker Container
Connection info of DB from other docker containers:
```
url = jdbc:oracle:thin:@oracle-db-12c:1521:ORCLCDB
user = NODO4_CFG
password = NODO4_CFG
```

⚠️ **Attention!** 

If you want to connect to DB from your local PC replace `oracle-db-12c` with `localhost`
```
local url = jdbc:oracle:thin:@localhost:1521:ORCLCDB
``` 

### Testing 🧪

#### Unit testing

by `junit` typing `mvn clean verify`
#### Integration testing

by `newman` & `postman` collection 🚀
- automatically  via Azure pipeline ( see `.devops` folder )
- manual typing `bash api-test/setup_env_api_test.sh <YOUR_STAGE> int` example for `localhost`, where `YOUR_STAGE` shoud be one of `{l,d,i,p}`

```
bash api-test/setup_env_api_test.sh l int
```

#### Load testing

by `k6` & `postman` collection 🚀
- automatically  via Azure pipeline ( see `.devops` folder )
- manual typing `bash api-test/setup_env_api_test.sh <YOUR_STAGE> load` example for `localhost`, where `YOUR_STAGE` shoud be one of `{l,d,i,p}`

```
bash api-test/setup_env_api_test.sh l load
```

---

## BIN table 🏦

Section to browse and manage the BIN table used by afm-calculator (Azure Table Storage, one table per
environment). It is the Java port of the `binmgr` CLI of `pagopa-afm-calculator/scripts`: every operation
has an **analyze** step (dry-run, nothing is written) and an **apply** step.

| Endpoint | Purpose |
|---|---|
| `GET /bin-table/info` | Environment, table and storage account served by this instance |
| `GET /bin-table/rows` | Rows of the table, filtered by `bin` (prefix), `abi` (prefix), `circuit` (any part, ignoring case), paginated |
| `POST /bin-table/add/analyze` | Multipart `.xlsx` (+ `update` flag): plan with errors/warnings per code (`ADD-E..`/`ADD-W..`) and overlapping ranges |
| `POST /bin-table/add/apply` | Same file + `fingerprint` (+ `label`): backup, then delete (update mode) and insert |
| `POST /bin-table/migrate/analyze` | Multipart CSV `BIN;ABI_FROM;ABI_TO`: plan with `MIG-E..`/`MIG-W..` codes |
| `POST /bin-table/migrate/apply` | Same file + `fingerprint` (+ `label`): backup, then change only the `ABI` of the rows |
| `POST /bin-table/changes/analyze` | JSON `operations` (insert / update / delete of single rows): plan with `ROW-` and `ADD-` codes |
| `POST /bin-table/changes/apply` | Same operations + `fingerprint` (+ `label`): backup, then write |
| `POST /bin-table/backups` | Takes a manual backup (optional JSON `{label}`) |
| `GET /bin-table/backups` | Lists the backups, newest first, paginated (`page` from 0, `limit` default 50; `from`, `to`: ISO-8601; a date alone means the whole day, no zone means UTC) |
| `DELETE /bin-table/backups/{backupName}` | Deletes one backup (`yyyyMMddTHHmmssZ_operation.csv`, as in the list); `404` if it is not a backup of this table. It cannot be undone |
| `POST /bin-table/restore/analyze` | JSON `{backup_name}`: integrity check of the backup (`RST-E..`) and diff with the table |
| `POST /bin-table/restore/apply` | JSON `{backup_name, fingerprint, label}`: pre-restore backup, then the table is brought back to the backup |

### How a write works
1. The analysis returns a `fingerprint` (sha256 of the table as it was analysed).
2. The apply re-reads the table: if it changed meanwhile the answer is `409` (analyze again). If the plan has a
   blocking error the answer is `422` and nothing is written. An empty plan writes nothing and takes no backup.
3. **A backup is stored before the first write**; if it fails nothing is written (`500`).
4. The rows are written and the table is read again to verify the result.
5. Azure Table Storage has no transaction across BINs, so a write can stop halfway: the apply then answers `200`
   with `completed=false` and the list of `failures`; the backup is the way back (restore).

### Backups
Blob `<table>/<yyyyMMdd'T'HHmmss'Z'>_<operation>.csv` in the container `BIN_TABLE_BACKUP_CONTAINER`, same format as the
CLI. Operations: `add`, `add-update`, `migrate`, `manual`, `pre-restore`, `row-edit`. Metadata: `operation`,
`row_count`, `sha256`, `created_by`, `tool_version`, `source_table`, `created_utc`, `label` and, for `add`,
`add-update` and `migrate`, `source_file` (name of the uploaded Excel/CSV). The container must already exist: the
code never creates it. A backup of an operation holds the table **before** that operation.

### Manual row changes (`ROW-` codes)
Operations are simulated in order and are all-or-nothing. An insert follows the rules of `add`; an update is judged only on the
columns it changes (legacy rows are not blocked by what the update does not touch). Keys cannot change.
Blocking: `ROW-E01` malformed set, `E02` row not found, `E03` key change, `E04` invalid range, `E05` row touched twice.
Warnings: `ROW-W01` imprecise range, `W02` overlap with other ABIs, `W03` BIN left uncovered.

The domain rules are covered by plain JUnit tests in `src/test/java/.../core/bintable` (`AddPlannerTest`,
`MigratePlannerTest`, `RestorePlannerTest`, `ChangeSetPlannerTest`, ...).

| Configuration | Description |
|---|---|
| `ENV` | `dev`, `uat` or `prod`, set by each helm chart (locally set it yourself). It fixes the table name; any other value makes the endpoints answer `503` |
| `BIN_TABLE_STORAGE_CONNECTION_STRING` | Secret: connection string of the storage account of the BIN table of this environment. When empty the endpoints answer `503` |
| `BIN_TABLE_BACKUP_CONTAINER` | Blob container of the backups, default `bin-table-backups` (set explicitly in the helm env-config). It must exist in the same storage account |

## Contributors 👥
Made with ❤️ by PagoPa S.p.A.

### Mainteiners
See `CODEOWNERS` file
