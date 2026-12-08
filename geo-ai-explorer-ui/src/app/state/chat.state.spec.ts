/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { parseText } from './chat.state';

describe('parseText', () => {
  const parse = (text: string) => parseText({ id: '1', sender: 'system', text, mappable: false, purpose: 'standard', statements: [] }).parsedText;

  const link = (label: string, uri: string) => `[${label}](#/internalLocationInspect/${encodeURIComponent(uri)})`;

  it('rewrites markdown links and autolinks in prose', () => {
    expect(parse('See [Reach 25](https://spn.geoprism.net/reach25) and <https://spn.geoprism.net/x>.'))
      .toBe(`See ${link('Reach 25', 'https://spn.geoprism.net/reach25')} and ${link('https://spn.geoprism.net/x', 'https://spn.geoprism.net/x')}.`);
  });

  it('leaves IRIs in a fenced SPARQL block alone', () => {
    const text = 'Here is the query:\n\n```sparql\nPREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>\nSELECT (COUNT(?s) AS ?n)\nFROM <https://spn.geoprism.net/spn>\nWHERE { ?s rdf:type ?t }\n```\n';

    expect(parse(text)).toBe(text);
  });

  it('leaves a code block alone when the model never closed it', () => {
    const text = '```\nPREFIX obj: <https://spn.geoprism.net#>\nSELECT ?s';

    expect(parse(text)).toBe(text);
  });

  it('leaves ~~~ fenced blocks and inline code alone', () => {
    expect(parse('~~~\nFROM <https://a.example/g>\n~~~')).toBe('~~~\nFROM <https://a.example/g>\n~~~');
    expect(parse('Use `FROM <https://a.example/g>` here')).toBe('Use `FROM <https://a.example/g>` here');
    expect(parse('Use ``a ` b <https://a.example/g>`` here')).toBe('Use ``a ` b <https://a.example/g>`` here');
  });

  it('still rewrites links before and after code', () => {
    expect(parse('<https://a.example/1>\n```\n<https://a.example/2>\n```\n[One](https://a.example/3)'))
      .toBe(`${link('https://a.example/1', 'https://a.example/1')}\n\`\`\`\n<https://a.example/2>\n\`\`\`\n${link('One', 'https://a.example/3')}`);
  });

  it('copes with a message that has no text', () => {
    expect(parse(undefined as unknown as string)).toBe('');
  });
});
