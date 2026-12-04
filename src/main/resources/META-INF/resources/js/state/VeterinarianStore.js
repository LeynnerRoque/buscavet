import { DEFAULT_FILTERS } from "../ui/EstablishmentFilterView.js";

export class VeterinarianStore {
    state = {
        establishments: [],
        veterinarians: [],
        selectedItem: null,
        filters: { ...DEFAULT_FILTERS, types: [] },
        location: null,
        loading: false,
        syncState: "ready",
        error: null
    };

    listeners = new Set();

    subscribe(listener) {
        this.listeners.add(listener);
        listener(this.state);
        return () => this.listeners.delete(listener);
    }

    setState(changes) {
        this.state = { ...this.state, ...changes };
        this.listeners.forEach((listener) => listener(this.state));
    }
}
