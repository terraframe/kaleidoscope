/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ButtonModule } from 'primeng/button';
import { FontAwesomeModule } from '@fortawesome/angular-fontawesome';
import {
  faChevronDown,
  faChevronRight,
  faFileLines,
  faMagnifyingGlassChart,
  faNoteSticky,
  faXmark,
} from '@fortawesome/free-solid-svg-icons';

import { Fact, Project } from '../../models/chat.model';
import { ReportSection, ReportSelection, ReportTemplate } from '../../models/report.model';
import { ErrorService } from '../../service/error-service.service';
import { ProjectService } from '../../service/project.service';
import { renderMarkdown } from '../../util/markdown.util';
import { removeFactFromSelection } from './report-selection.util';

/**
 * The setup panel of a report chat: pick a template and a project, place the
 * project's facts in the template's sections, add notes, then generate.
 *
 * The report selection belongs to the conversation, which the parent owns and
 * saves. This component changes `report` in place and emits `changed` after
 * each change so the parent can save it.
 */
@Component({
  selector: 'report-setup',
  imports: [CommonModule, FormsModule, ButtonModule, FontAwesomeModule],
  templateUrl: './report-setup.component.html',
  styleUrl: './report-setup.component.scss',
})
export class ReportSetupComponent {
  private _report!: ReportSelection;

  @Input({ required: true })
  set report(report: ReportSelection) {
    // A different conversation's report: start with every section collapsed.
    if (report !== this._report) {
      this.expandedSections.clear();
    }

    this._report = report;
  }

  get report(): ReportSelection {
    return this._report;
  }

  @Input() templates: ReportTemplate[] = [];
  @Input() projects: Project[] = [];
  /** True once the projects have loaded, so an empty list really means none. */
  @Input() projectsLoaded = false;
  /** Every loaded fact; the report can use those in its project. */
  @Input() facts: Fact[] = [];
  /** True while the conversation is busy, which disables Generate. */
  @Input() loading = false;

  /** The report selection was changed in place and should be saved. */
  @Output() changed = new EventEmitter<void>();
  /** A project was created from the project step. */
  @Output() projectCreated = new EventEmitter<Project>();
  /** The user wants to explore data to find facts for this project. */
  @Output() exploreForFacts = new EventEmitter<number | null>();
  /** The user asked to generate the report. */
  @Output() generate = new EventEmitter<void>();

  readonly reportChatIcon = faFileLines;
  readonly explorationChatIcon = faMagnifyingGlassChart;
  readonly expandIcon = faChevronDown;
  readonly sectionCollapsedIcon = faChevronRight;
  readonly sectionNotesIcon = faNoteSticky;
  readonly removeIcon = faXmark;

  /** The project step's "+ New project…" option, and its name box. */
  readonly NEW_PROJECT = 'new' as const;
  creatingProject = false;
  creatingProjectRequest = false;
  newProjectName = '';
  /** Names of the expanded sections in the Facts by section step. */
  readonly expandedSections = new Set<string>();

  constructor(
    private projectService: ProjectService,
    private errorService: ErrorService
  ) {}

  get selectedTemplate(): ReportTemplate | undefined {
    const templateId = this.report.templateId;

    return this.templates.find((t) => t.id === templateId);
  }

  get selectedProject(): Project | undefined {
    const projectId = this.report.projectId;

    return projectId == null ? undefined : this.projects.find((p) => p.id === projectId);
  }

  /** Facts that can be picked for the report: those in its project. */
  get availableReportFacts(): Fact[] {
    const projectId = this.selectedProject?.id;

    return projectId == null ? [] : this.facts.filter((f) => f.projectId === projectId);
  }

  get selectedFacts(): Fact[] {
    const ids = this.report.factIds;

    return this.facts.filter((f) => f.id != null && ids.includes(f.id));
  }

  selectTemplate(templateId: string): void {
    const report = this.report;

    report.templateId = report.templateId === templateId ? null : templateId;

    // Keep assignments to sections the new template shares by name. Facts in
    // the other sections stay in the report, unassigned.
    const sectionNames = new Set(this.selectedTemplate?.sections.map((s) => s.name) ?? []);
    report.sectionFacts = Object.fromEntries(
      Object.entries(report.sectionFacts).filter(([name]) => sectionNames.has(name))
    );
    // Notes are the user's own writing, so keep them even for sections the
    // new template doesn't have; switching back brings them back.
    this.expandedSections.clear();

    this.changed.emit();
  }

  /** The project step shows a name box instead of the dropdown. */
  get showNewProjectForm(): boolean {
    return this.creatingProject || (this.projectsLoaded && this.projects.length === 0);
  }

  onReportProjectSelect(value: number | typeof this.NEW_PROJECT | null): void {
    if (value === this.NEW_PROJECT) {
      this.creatingProject = true;
      this.newProjectName = '';
    } else {
      this.selectProject(value);
    }
  }

  cancelNewProject(): void {
    this.creatingProject = false;
    this.newProjectName = '';
  }

  /**
   * Creates a project and selects it. A name that matches an existing project
   * (ignoring case) selects that one instead.
   */
  createReportProject(): void {
    const name = this.newProjectName.trim();

    if (!name || this.creatingProjectRequest) {
      return;
    }

    const existing = this.projects.find((p) => p.id != null && p.name.toLowerCase() === name.toLowerCase());

    if (existing) {
      this.selectProject(existing.id!);
      this.cancelNewProject();
      return;
    }

    this.creatingProjectRequest = true;
    this.projectService
      .create(name)
      .then((project) => {
        // The parent owns the project list; update ours now so the new
        // project resolves as selected before the input comes back.
        this.projects = [project, ...this.projects];
        this.projectCreated.emit(project);
        this.selectProject(project.id!);
        this.cancelNewProject();
      })
      .catch((error) => this.errorService.handleError(error))
      .finally(() => (this.creatingProjectRequest = false));
  }

  selectProject(projectId: number | null): void {
    const report = this.report;

    if (report.projectId === projectId) {
      return;
    }

    report.projectId = projectId;
    // Facts belong to a project, so a different project clears the picks.
    report.factIds = [];
    report.sectionFacts = {};
    this.changed.emit();
  }

  /** Removes a fact from the report and from every section it was in. */
  removeFactFromReport(fact: Fact): void {
    if (fact.id == null) {
      return;
    }

    removeFactFromSelection(this.report, fact.id);
    this.changed.emit();
  }

  factsInSection(section: ReportSection): Fact[] {
    const ids = this.report.sectionFacts[section.name] ?? [];

    return ids.map((id) => this.facts.find((f) => f.id === id)).filter((f): f is Fact => f != null);
  }

  /** Project facts that can still be added to a section. */
  factsAssignableToSection(section: ReportSection): Fact[] {
    const ids = this.report.sectionFacts[section.name] ?? [];

    return this.availableReportFacts.filter((f) => f.id != null && !ids.includes(f.id));
  }

  /** Facts in the report that aren't assigned to any section of the template. */
  get unassignedFacts(): Fact[] {
    const report = this.report;
    const template = this.selectedTemplate;
    const assigned = new Set((template?.sections ?? []).flatMap((s) => report.sectionFacts[s.name] ?? []));

    return this.selectedFacts.filter((f) => f.id != null && !assigned.has(f.id));
  }

  get requiredSectionCoverage(): { covered: number; total: number } {
    const required = this.selectedTemplate?.sections.filter((s) => s.required) ?? [];

    return {
      covered: required.filter((s) => this.sectionHasContent(s)).length,
      total: required.length,
    };
  }

  /** A section has content once it has a fact or some notes. */
  sectionHasContent(section: ReportSection): boolean {
    const report = this.report;

    return (
      (report.sectionFacts[section.name]?.length ?? 0) > 0 || (report.sectionNotes[section.name]?.trim().length ?? 0) > 0
    );
  }

  isSectionExpanded(section: ReportSection): boolean {
    return this.expandedSections.has(section.name);
  }

  toggleSection(section: ReportSection): void {
    if (this.expandedSections.has(section.name)) {
      this.expandedSections.delete(section.name);
    } else {
      this.expandedSections.add(section.name);
    }
  }

  sectionNotes(section: ReportSection): string {
    return this.report.sectionNotes[section.name] ?? '';
  }

  setSectionNotes(section: ReportSection, notes: string): void {
    const report = this.report;

    if (notes.length > 0) {
      report.sectionNotes[section.name] = notes;
    } else {
      delete report.sectionNotes[section.name];
    }

    this.changed.emit();
  }

  /** Generate needs a template and a project; the rest is up to the user. */
  get canGenerateReport(): boolean {
    return !!this.report.templateId && this.selectedProject != null && !this.loading;
  }

  onGenerate(): void {
    if (this.canGenerateReport) {
      this.generate.emit();
    }
  }

  onExploreForFacts(): void {
    this.exploreForFacts.emit(this.selectedProject?.id ?? null);
  }

  sectionExampleHtml(section: ReportSection): string {
    return renderMarkdown(section.example);
  }

  assignFactToSection(section: ReportSection, factId: number): void {
    const report = this.report;

    if (!Number.isFinite(factId)) {
      return;
    }

    const ids = report.sectionFacts[section.name] ?? [];

    if (!ids.includes(factId)) {
      report.sectionFacts[section.name] = [...ids, factId];
    }

    if (!report.factIds.includes(factId)) {
      report.factIds = [...report.factIds, factId];
    }

    this.changed.emit();
  }

  /** Handles the "Add fact" dropdown on a section, then resets it. */
  onAssignFactSelect(event: Event, section: ReportSection): void {
    const select = event.target as HTMLSelectElement;

    this.assignFactToSection(section, Number(select.value));
    select.value = '';
  }

  /**
   * Takes a fact out of one section. A fact that ends up in no section leaves
   * the report, so the report's facts are always the ones placed somewhere
   * (apart from those left over when a template change drops their section).
   */
  unassignFactFromSection(section: ReportSection, fact: Fact): void {
    const report = this.report;
    const factId = fact.id;

    if (factId == null) {
      return;
    }

    report.sectionFacts[section.name] = (report.sectionFacts[section.name] ?? []).filter((id) => id !== factId);

    const stillAssigned = Object.values(report.sectionFacts).some((ids) => ids.includes(factId));

    if (!stillAssigned) {
      report.factIds = report.factIds.filter((id) => id !== factId);
    }

    this.changed.emit();
  }
}
