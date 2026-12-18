/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';

import { ReportSetupComponent } from './report-setup.component';
import { provideTestApp } from '../../testing/test-providers';
import { Fact, Project } from '../../models/chat.model';
import { ReportSelection } from '../../models/report.model';
import { apiBase } from '../../service/url.util';
import { TEMPLATES } from '../../testing/report-templates.fixture';

const PROJECTS: Project[] = [
  { id: 1, name: 'Upper Guadalupe River GRR' },
  { id: 2, name: 'Lower Mississippi Levee Assessment' },
];

const FACTS: Fact[] = [
  {
    id: 101,
    projectId: 1,
    projectName: 'Upper Guadalupe River GRR',
    name: 'Population in the 1% floodplain',
    description: 'Census population inside the 1% floodplain.',
    text: 'About 42,180 people.',
    statements: ['SELECT (SUM(?pop) AS ?total) WHERE { }'],
  },
  {
    id: 102,
    projectId: 1,
    projectName: 'Upper Guadalupe River GRR',
    name: 'Schools at risk of flooding',
    description: 'Schools in leveed areas.',
    text: '14 schools.',
    statements: [],
  },
  {
    id: 201,
    projectId: 2,
    projectName: 'Lower Mississippi Levee Assessment',
    name: 'Leveed area real property value',
    description: 'Real property protected by the levee system.',
    text: 'About $2.1B.',
    statements: [],
  },
];

function emptyReport(): ReportSelection {
  return { templateId: null, projectId: null, factIds: [], sectionFacts: {}, sectionNotes: {} };
}

describe('ReportSetupComponent', () => {
  let component: ReportSetupComponent;
  let fixture: ComponentFixture<ReportSetupComponent>;
  let http: HttpTestingController;
  let report: ReportSelection;

  /** Lets pending promise callbacks run (the app is zoneless, so whenStable doesn't wait for them). */
  const settle = () => new Promise((resolve) => setTimeout(resolve));

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ReportSetupComponent],
      providers: provideTestApp(),
    }).compileComponents();

    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ReportSetupComponent);
    component = fixture.componentInstance;

    report = emptyReport();
    fixture.componentRef.setInput('report', report);
    fixture.componentRef.setInput('templates', TEMPLATES);
    fixture.componentRef.setInput('projects', PROJECTS);
    fixture.componentRef.setInput('projectsLoaded', true);
    fixture.componentRef.setInput('facts', FACTS);
    fixture.detectChanges();
  });

  it('clears picked facts when the project changes', () => {
    component.selectTemplate('PLAN_EVAL_234');
    component.selectProject(1);
    const section = component.selectedTemplate!.sections[0];
    component.assignFactToSection(section, component.availableReportFacts[0].id!);

    expect(component.availableReportFacts.every((f) => f.projectId === 1)).toBeTrue();

    component.selectProject(2);

    expect(report.factIds).toEqual([]);
    expect(component.factsInSection(section)).toEqual([]);
  });

  it('assigns facts to template sections', () => {
    component.selectTemplate('PLAN_EVAL_234');
    component.selectProject(1);
    const [first, second] = component.selectedTemplate!.sections;
    const fact = component.availableReportFacts[0];
    component.assignFactToSection(first, fact.id!);
    component.assignFactToSection(second, fact.id!);

    expect(component.factsInSection(first)).toEqual([fact]);
    expect(component.factsInSection(second)).toEqual([fact]);
    expect(report.factIds).toEqual([fact.id!]);
    expect(component.factsAssignableToSection(first)).not.toContain(fact);

    // Still in another section, so it stays in the report
    component.unassignFactFromSection(first, fact);
    expect(report.factIds).toEqual([fact.id!]);

    // In no section now, so it leaves the report
    component.unassignFactFromSection(second, fact);
    expect(report.factIds).toEqual([]);
  });

  it('adds several facts to one section from its dropdown, which stays visible', () => {
    component.selectTemplate('PLAN_EVAL_234');
    component.selectProject(1);
    const section = component.selectedTemplate!.sections[0];
    fixture.detectChanges();

    const dropdown = (): HTMLSelectElement =>
      fixture.nativeElement.querySelector('.section-assignment .add-fact-select');
    const pick = (id: number) => {
      dropdown().value = String(id);
      dropdown().dispatchEvent(new Event('change'));
      fixture.detectChanges();
    };

    expect(dropdown().options[0].textContent!.trim()).toBe('+ Add fact');

    pick(101);
    expect(dropdown().options[0].textContent!.trim()).toBe('+ Add another fact');
    expect(dropdown().disabled).toBeFalse();

    pick(102);
    expect(component.factsInSection(section).map((f) => f.id)).toEqual([101, 102]);
    // Project 1 has no facts left, so the dropdown says so instead of vanishing
    expect(dropdown().disabled).toBeTrue();
    expect(dropdown().options[0].textContent!.trim()).toBe('No more facts');
  });

  it('stores and clears section notes', () => {
    component.selectTemplate('PLAN_EVAL_234');
    const section = component.selectedTemplate!.sections[0];

    component.setSectionNotes(section, 'Use the 2023 price level throughout.');

    expect(report.sectionNotes[section.name]).toBe('Use the 2023 price level throughout.');

    component.setSectionNotes(section, '');
    expect(report.sectionNotes[section.name]).toBeUndefined();
  });

  it('shows template context and notes when a section is expanded', () => {
    component.selectTemplate('PLAN_EVAL_234');
    component.selectProject(1);
    const section = component.selectedTemplate!.sections[0];
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('.section-details')).toBeNull();

    (fixture.nativeElement.querySelector('.section-assignment-header') as HTMLButtonElement).click();
    fixture.detectChanges();

    const details: HTMLElement = fixture.nativeElement.querySelector('.section-details');
    expect(details.querySelector('.section-summary')!.textContent).toContain(section.summary.substring(0, 40));
    expect(details.querySelector('.section-example')).not.toBeNull();
    expect(details.querySelector('textarea')).not.toBeNull();
  });

  it('shows the template sections before a project is picked, without fact pickers', () => {
    component.selectTemplate('PLAN_EVAL_234');
    fixture.detectChanges();

    const cards = fixture.nativeElement.querySelectorAll('.section-assignment');
    expect(cards.length).toBe(component.selectedTemplate!.sections.length);
    expect(fixture.nativeElement.querySelector('.add-fact-select')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Pick a project to add its facts to sections.');

    // Notes can still be written before there is a project
    (cards[0].querySelector('.section-assignment-header') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.section-details textarea')).not.toBeNull();
  });

  it('collapses every section when it is given a different report', () => {
    component.selectTemplate('PLAN_EVAL_234');
    const section = component.selectedTemplate!.sections[0];
    component.toggleSection(section);

    fixture.componentRef.setInput('report', report);
    expect(component.isSectionExpanded(section)).toBeTrue();

    fixture.componentRef.setInput('report', { ...emptyReport(), templateId: 'PLAN_EVAL_234' });
    expect(component.isSectionExpanded(section)).toBeFalse();
  });

  it('generates a PDF from the button and a Word document from its menu', async () => {
    const generate = jasmine.createSpy('generate');
    component.generate.subscribe(generate);
    component.selectTemplate('PLAN_EVAL_234');
    component.selectProject(1);
    fixture.changeDetectorRef.markForCheck();
    fixture.detectChanges();

    const [button, dropdown]: HTMLButtonElement[] = Array.from(
      fixture.nativeElement.querySelectorAll('p-splitbutton button')
    );
    button.click();
    expect(generate).toHaveBeenCalledOnceWith('pdf');

    dropdown.click();
    fixture.detectChanges();
    await settle();

    const items = Array.from(document.querySelectorAll<HTMLElement>('.p-tieredmenu-item-link'));
    expect(items.map((item) => item.textContent?.trim())).toEqual(['Generate Word report']);
    items[0].click();
    expect(generate.calls.mostRecent().args).toEqual(['docx']);
  });

  it('disables the button and its menu while busy', () => {
    component.selectTemplate('PLAN_EVAL_234');
    component.selectProject(1);
    fixture.componentRef.setInput('loading', true);
    fixture.detectChanges();

    const buttons: HTMLButtonElement[] = Array.from(fixture.nativeElement.querySelectorAll('p-splitbutton button'));
    expect(buttons.map((b) => b.disabled)).toEqual([true, true]);
    expect(buttons[0].querySelector('.fa-spinner.fa-spin')).not.toBeNull();
  });

  it('asks to generate only once a template and project are picked, and not while busy', () => {
    const generate = jasmine.createSpy('generate');
    component.generate.subscribe(generate);

    component.onGenerate('pdf');
    expect(generate).not.toHaveBeenCalled();

    component.selectTemplate('PLAN_EVAL_234');
    component.selectProject(1);
    component.onGenerate('pdf');
    expect(generate).toHaveBeenCalledTimes(1);

    fixture.componentRef.setInput('loading', true);
    expect(component.canGenerateReport).toBeFalse();
    component.onGenerate('pdf');
    expect(generate).toHaveBeenCalledTimes(1);
  });

  it('toggles a section from anywhere on its card, but not from its controls', () => {
    component.selectTemplate('PLAN_EVAL_234');
    component.selectProject(1);
    const section = component.selectedTemplate!.sections[0];
    component.assignFactToSection(section, component.availableReportFacts[0].id!);
    fixture.detectChanges();

    const card: HTMLElement = fixture.nativeElement.querySelector('.section-assignment');

    card.querySelector<HTMLElement>('.section-facts')!.click();
    expect(component.isSectionExpanded(section)).toBeTrue();

    card.querySelector<HTMLElement>('.add-fact-select')!.click();
    card.querySelector<HTMLElement>('.assigned-fact-remove')!.click();
    fixture.detectChanges();
    expect(component.isSectionExpanded(section)).toBeTrue();
    expect(component.factsInSection(section)).toEqual([]);

    card.querySelector<HTMLElement>('.section-details textarea')!.click();
    expect(component.isSectionExpanded(section)).toBeTrue();

    card.querySelector<HTMLElement>('.section-assignment-header')!.click();
    expect(component.isSectionExpanded(section)).toBeFalse();
  });

  it('lists facts as not in a section when a template change drops their section', () => {
    component.selectTemplate('PLAN_EVAL_234');
    component.selectProject(1);
    const fact = component.availableReportFacts[0];
    // Only PLAN_EVAL_234 has this section
    component.assignFactToSection(component.selectedTemplate!.sections[1], fact.id!);

    expect(component.unassignedFacts).toEqual([]);

    component.selectTemplate('PLAN_EVAL');

    expect(component.unassignedFacts).toEqual([fact]);

    component.assignFactToSection(component.selectedTemplate!.sections[0], fact.id!);

    expect(component.unassignedFacts).toEqual([]);
  });

  it('shows each template description on its card, with no links to click by mistake', () => {
    const cards = Array.from<HTMLElement>(fixture.nativeElement.querySelectorAll('.template-option'));

    expect(cards.length).toBe(TEMPLATES.length);
    cards.forEach((card, i) => {
      expect(card.querySelector('.template-description')!.textContent!.trim()).toBe(TEMPLATES[i].description!);
      expect(card.querySelector('a')).toBeNull();
    });
  });

  describe('project step', () => {
    beforeEach(() => {
      component.selectTemplate('PLAN_EVAL_234');
    });

    it('treats a project that no longer exists as none', () => {
      report.projectId = 999;

      expect(component.selectedProject).toBeUndefined();
      expect(component.availableReportFacts).toEqual([]);
      expect(component.canGenerateReport).toBeFalse();
    });

    it('shows the name box when there are no projects', () => {
      expect(component.showNewProjectForm).toBeFalse();
      fixture.componentRef.setInput('projects', []);
      expect(component.showNewProjectForm).toBeTrue();
    });

    it('creates a project from "+ New project…", selects it and reports it', async () => {
      const created = jasmine.createSpy('projectCreated');
      component.projectCreated.subscribe(created);

      component.onReportProjectSelect(component.NEW_PROJECT);
      expect(component.showNewProjectForm).toBeTrue();

      component.newProjectName = ' Kerr Dam ';
      component.createReportProject();
      const req = http.expectOne(apiBase() + 'api/projects');
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toEqual({ name: 'Kerr Dam' });
      req.flush({ id: 3, name: 'Kerr Dam' });
      await settle();

      expect(created).toHaveBeenCalledWith({ id: 3, name: 'Kerr Dam' });
      expect(component.selectedProject).toEqual({ id: 3, name: 'Kerr Dam' });
      expect(report.projectId).toBe(3);
      expect(component.showNewProjectForm).toBeFalse();
    });

    it('selects an existing project instead of creating one with the same name', () => {
      component.onReportProjectSelect(component.NEW_PROJECT);
      component.newProjectName = 'upper guadalupe river grr';
      component.createReportProject();

      http.expectNone(apiBase() + 'api/projects');
      expect(component.selectedProject?.id).toBe(1);
    });

    it('asks to explore for facts in the selected project', () => {
      const explore = jasmine.createSpy('exploreForFacts');
      component.exploreForFacts.subscribe(explore);

      component.selectProject(2);
      component.onExploreForFacts();

      expect(explore).toHaveBeenCalledWith(2);
    });
  });

  describe('Save', () => {
    const button = (): HTMLButtonElement => fixture.nativeElement.querySelector('.report-setup-save button');

    it('is disabled and shows Saved when there is nothing to save', () => {
      expect(button().disabled).toBeTrue();
      expect(button().textContent).toContain('Saved');
    });

    it('asks to save when there are unsaved changes', () => {
      const save = jasmine.createSpy('save');
      component.save.subscribe(save);

      fixture.componentRef.setInput('dirty', true);
      fixture.detectChanges();

      expect(button().disabled).toBeFalse();
      expect(button().textContent).toContain('Save');

      button().click();

      expect(save).toHaveBeenCalledTimes(1);
    });

    it('is disabled while saving', () => {
      const save = jasmine.createSpy('save');
      component.save.subscribe(save);

      fixture.componentRef.setInput('dirty', true);
      fixture.componentRef.setInput('saving', true);
      fixture.detectChanges();

      expect(button().disabled).toBeTrue();
      expect(button().textContent).toContain('Saving');

      component.onSave();

      expect(save).not.toHaveBeenCalled();
    });
  });
});
