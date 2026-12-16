## ADDED Requirements

### Requirement: Optional Chrome background support

The tunnel SHALL offer an off-by-default local Chrome CDP switch to bind stable Chrome using Custom Tabs while the foreground tunnel service is active. The binding SHALL work independently of the ADB mode and SHALL NOT grant debugging access, open a page or add a network listener.

#### Scenario: Restore a saved choice
- **WHEN** the tunnel service starts with Chrome background support selected in either ADB mode
- **THEN** it requests a priority-preserving Chrome binding and reports its state separately from CDP connectivity

#### Scenario: Release resources
- **WHEN** the user turns the switch off or stops the tunnel
- **THEN** the service releases the binding and cancels pending retries without closing Chrome

#### Scenario: Browser unavailable
- **WHEN** stable Chrome is missing or its service cannot be bound
- **THEN** the UI reports the problem and the tunnel continues normally
