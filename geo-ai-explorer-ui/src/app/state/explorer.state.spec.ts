import { GeoObject } from '../models/geoobject.model';
import {
  canSelectInspectedObject,
  ExplorerActions,
  explorerReducer,
  ExplorerStateModel,
  initialState,
  WorkflowStep,
} from './explorer.state';

function geoObject(uri: string): GeoObject {
  return { type: 'Feature', geometry: null, properties: { uri, type: 'T', label: uri } } as unknown as GeoObject;
}

function canSelect(state: ExplorerStateModel): boolean {
  return canSelectInspectedObject.projector(state, undefined) as boolean;
}

describe('canSelectInspectedObject', () => {
  it('offers to select an option of an ambiguous answer opened from the chat', () => {
    const state = explorerReducer(
      initialState,
      ExplorerActions.setWorkflowStep({
        step: WorkflowStep.InspectObject,
        data: geoObject('a'),
        disambiguationCandidates: ['a', 'b'],
      })
    );

    expect(canSelect(state)).toBeTrue();
  });

  it('does not offer it for a location opened from an ordinary answer', () => {
    const state = explorerReducer(
      initialState,
      ExplorerActions.setWorkflowStep({ step: WorkflowStep.InspectObject, data: geoObject('a') })
    );

    expect(canSelect(state)).toBeFalse();
  });

  it('does not offer it for an object that is not one of the options', () => {
    let state = explorerReducer(
      initialState,
      ExplorerActions.setWorkflowStep({
        step: WorkflowStep.InspectObject,
        data: geoObject('a'),
        disambiguationCandidates: ['a', 'b'],
      })
    );
    state = explorerReducer(
      state,
      ExplorerActions.appendWorkflowStep({ step: WorkflowStep.InspectObject, data: geoObject('neighbor') })
    );

    expect(canSelect(state)).toBeFalse();

    state = explorerReducer(state, ExplorerActions.backWorkflowStep());

    expect(canSelect(state)).toBeTrue();
  });

  it('forgets the options when the workflow step is set again', () => {
    let state = explorerReducer(
      initialState,
      ExplorerActions.setWorkflowStep({
        step: WorkflowStep.InspectObject,
        data: geoObject('a'),
        disambiguationCandidates: ['a'],
      })
    );
    state = explorerReducer(state, ExplorerActions.setWorkflowStep({ step: WorkflowStep.FullScreenChat }));

    expect(state.disambiguationCandidates).toEqual([]);
  });

  it('still offers it after coming from the disambiguation table', () => {
    expect(canSelectInspectedObject.projector(initialState, WorkflowStep.DisambiguateObject)).toBeTrue();
  });
});
