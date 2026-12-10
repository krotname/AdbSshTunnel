## ADDED Requirements

### Requirement: Закреплённый dev SSH backend
Android CI SHALL получать Sshd4a по точному SHA
`bb2d4ad2757ade43c4d11d18fa30c4e8aa415b82`. Подготовка SHALL исключать
неиспользуемые rsync compression libraries и сохранять общий native target
обоих дистрибутивов. Runner, общий кэш, пределы и параллелизм SHALL сохраняться.

#### Scenario: Подготовка нового dev
- **WHEN** CI подготавливает закреплённый backend
- **THEN** собирается ограниченный Dropbear без SFTP, rsync и их submodules
