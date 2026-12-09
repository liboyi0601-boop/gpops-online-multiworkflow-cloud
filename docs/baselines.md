# Methods

| Method | CLI and result key | Implementation |
| --- | --- | --- |
| NOSF | `nosf` | NOSF as implemented in the common simulator |
| RMWS | `rmws` | Fixed-weight implementation used in the main comparison |
| GPOPS | `gpops` | Opportunity-preserving scheduler evaluated in the main comparison |
| SMWDSA | `smwdsa` | Supplied scheduling implementation with VM indexing that preserves scan and tie order in the regression fixtures |
| RMWS (published-rule reimplementation) | `rmws-published` | Separate implementation of the published rule in the same simulator |

The main figures compare the first four methods. The auxiliary RMWS comparison
keeps the two RMWS implementations as separate result series. All methods in a
matched case receive the same workload and share the simulator's physical
timing and billing conventions.
