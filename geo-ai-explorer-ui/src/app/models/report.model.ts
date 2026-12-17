/**
 * The kind of agent a chat conversation talks to. Chosen when the
 * conversation is created and fixed for its lifetime.
 */
export type ChatType = 'exploration' | 'report';

/** Mirrors net.geoprism.geoai.explorer.core.model.Section. */
export interface ReportSection {
  name: string;
  summary: string;
  example?: string;
}

/**
 * Mirrors net.geoprism.geoai.explorer.core.model.Reference: a statute,
 * regulation or guidance document that governs a template. (The server keeps
 * each reference's maintainer notes to itself.)
 */
export interface Reference {
  citation: string;
  title: string;
  url: string | null;
  /** What the document governs, e.g. "report-format". Free text. */
  role: string;
  /** The parts of the document that apply; empty when all of it does. */
  provisions: string[];
  /** What the document requires of the report. */
  summary: string;
}

/** Mirrors net.geoprism.geoai.explorer.core.model.ReportTemplate. */
export interface ReportTemplate {
  id: string;
  name: string;
  /** What the template covers, shown on its card. */
  description?: string;
  references: Reference[];
  sections: ReportSection[];
}

/**
 * The file formats a report can be exported as, which are also their file
 * extensions. Mirrors net.geoprism.geoai.explorer.core.model.ReportFormat.
 */
export type ReportFormat = 'pdf' | 'docx';

/** What a report generation chat has been set up with. */
export interface ReportSelection {
  templateId: string | null;
  projectId: number | null;
  /** Every fact in the report, whether or not it is assigned to a section. */
  factIds: number[];
  /** Section name -> ids of the facts assigned to it. A fact may be in several sections. */
  sectionFacts: Record<string, number[]>;
  /** Section name -> the user's own text for the agent to use in that section. */
  sectionNotes: Record<string, string>;
}
