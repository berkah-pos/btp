# Historical backup fixtures

Frozen synthetic JSON fixtures, with no real merchant or customer data. The field layout is taken from the historical `PosBackupService` serializer at the exact source commits below; these fixtures are not made by relabelling a current v10 export.

| Fixture | Schema | Serializer source |
|---|---:|---|
| `schema-v5.json` | 5 | `8bf3f91dcf21c4d553e86d6f675a2fe9b59fc5f6` |
| `schema-v6.json` | 6 | `bb5eb606ea3cd3dfa7e8bb47a75aef4072cdac99` |
| `schema-v7.json` | 7 | `6f3768430fd29c063e4a76b26ca16b72c76c389f` |

Schema v5 adds finance ledgers and inventory valuation. Schema v6 adds sale payment metadata while payment status is still absent. Schema v7 adds the transaction-item costing basis snapshot. The separate v2–v4 tests retain source-derived historical payloads because the repository contains no archived real user-exported backup files for those versions.
