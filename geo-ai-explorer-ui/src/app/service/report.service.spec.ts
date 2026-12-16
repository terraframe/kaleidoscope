/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';

import { ReportService } from './report.service';
import { provideTestApp } from '../testing/test-providers';
import { apiBase } from './url.util';

describe('ReportService', () => {
  it('starts the job with the format and downloads the finished file', async () => {
    TestBed.configureTestingModule({ providers: provideTestApp() });
    const service = TestBed.inject(ReportService);
    const http = TestBed.inject(HttpTestingController);
    const settle = () => new Promise((resolve) => setTimeout(resolve));
    const selection = { templateId: 'BASIC', projectId: 1, factIds: [], sectionFacts: {}, sectionNotes: {} };
    const file = new Blob(['docx']);

    const result = service.generate(selection, 'docx');

    const start = http.expectOne(apiBase() + 'api/report/generate/start?format=docx');
    expect(start.request.body).toEqual(selection);
    start.flush({ jobId: 'job-1' });
    await settle();

    http.expectOne(apiBase() + 'api/report/generate/status/job-1').flush({ jobId: 'job-1', status: 'SUCCEEDED' });
    await settle();

    http.expectOne(apiBase() + 'api/report/generate/result/job-1').flush(file);

    expect(await result).toBe(file);
    http.verify();
  });
});
