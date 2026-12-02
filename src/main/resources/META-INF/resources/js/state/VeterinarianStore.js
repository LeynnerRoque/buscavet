export class VeterinarianStore {
    state = {
        veterinarians: [],
        selectedVeterinarian: null,
        location: null,
        loading: false,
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
