# Spreadsheets and SmartSheets

- Spreadsheet: inspect `sheet.get_sheet_info` and `sheet.get_cell_data`;
  use available range-write / `sheet.operation_sheet` operations.
  Preserve unrelated cells, formulas and formatting.
- SmartSheet: list tables, fields and records first, then use
  `smartsheet.add_records` / `update_records` / `delete_records`
  with real typed field/record IDs. Field/view changes are separate.
- Use only currently available tools and their actual schemas. A read
  capability does not imply that a write capability is enabled.
- Check write results and read the affected range or records back.
  Never replay a timed-out write or treat missing data as empty cells.
