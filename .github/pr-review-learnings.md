# PR Reviewer learnings

Rules PR Reviewer follows in every review and chat reply on this repository, one per line starting with `- `.
Edit this file to change them.

- Before flagging data loss in a Flyway migration, check whether the base branch could ever have written the rows it touches (its write paths and startup load). Never suggest editing a migration that may already have run, because that breaks the checksum. Suggest a new `V<n>` instead.
- Before claiming a value can overflow a column or break a constraint, check the validation at the boundary. Domains go through `DomainNames.isValid`, which caps them at 253 characters, and the domain columns are `VARCHAR(255)`.
- Report only what the PR introduces or makes worse. The REST API is unauthenticated and binds all interfaces on purpose, because this is a LAN-only DNS sinkhole on a home device. Do not flag that as a finding unless the PR changes it.
