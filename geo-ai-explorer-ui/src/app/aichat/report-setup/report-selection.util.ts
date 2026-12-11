/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { ReportSelection } from '../../models/report.model';

/** Removes a fact from a report and from every section it was in. */
export function removeFactFromSelection(report: ReportSelection, factId: number): void {
  report.factIds = report.factIds.filter((id) => id !== factId);

  for (const name of Object.keys(report.sectionFacts)) {
    report.sectionFacts[name] = report.sectionFacts[name].filter((id) => id !== factId);
  }
}
