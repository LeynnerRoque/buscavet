export class CareApiService {
    async request(url, options = {}) {
        const { headers = {}, ...rest } = options;
        const response = await fetch(url, {
            credentials: "include",
            headers: {
                Accept: "application/json",
                ...(rest.body ? { "Content-Type": "application/json" } : {}),
                ...headers
            },
            ...rest
        });
        if (!response.ok) {
            const body = await response.json().catch(() => null);
            const error = new Error(body?.message || `Erro na requisição (HTTP ${response.status}).`);
            error.status = response.status;
            throw error;
        }
        if (response.status === 204) return null;
        return response.json();
    }

    // ---- Availability, Calendar & Requests ----
    async getAvailability(vetProfileId, dateStr, modality = "") {
        const params = new URLSearchParams({ vetProfileId: String(vetProfileId) });
        if (dateStr) params.set("date", dateStr);
        if (modality) params.set("modality", modality);
        return this.request(`/api/service-requests/availability?${params.toString()}`);
    }

    async getCalendarAvailability(vetProfileId, fromDateStr, toDateStr, modality = "") {
        const params = new URLSearchParams({ vetProfileId: String(vetProfileId) });
        if (fromDateStr) params.set("from", fromDateStr);
        if (toDateStr) params.set("to", toDateStr);
        if (modality) params.set("modality", modality);
        return this.request(`/api/service-requests/calendar/availability?${params.toString()}`);
    }

    async getVetCalendar(fromDateStr, toDateStr) {
        const params = new URLSearchParams();
        if (fromDateStr) params.set("from", fromDateStr);
        if (toDateStr) params.set("to", toDateStr);
        const query = params.toString();
        return this.request(`/api/vet-portal/me/calendar${query ? `?${query}` : ""}`);
    }

    async getTutorCalendar(fromDateStr, toDateStr) {
        const params = new URLSearchParams();
        if (fromDateStr) params.set("from", fromDateStr);
        if (toDateStr) params.set("to", toDateStr);
        const query = params.toString();
        return this.request(`/api/tutor/me/calendar${query ? `?${query}` : ""}`);
    }

    async listScheduleBlocks(fromDateStr = "", toDateStr = "") {
        const params = new URLSearchParams();
        if (fromDateStr) params.set("from", fromDateStr);
        if (toDateStr) params.set("to", toDateStr);
        const query = params.toString();
        return this.request(`/api/vet-portal/me/schedule-blocks${query ? `?${query}` : ""}`);
    }

    async createScheduleBlock(payload) {
        return this.request("/api/vet-portal/me/schedule-blocks", {
            method: "POST",
            body: JSON.stringify(payload)
        });
    }

    async deleteScheduleBlock(blockId) {
        return this.request(`/api/vet-portal/me/schedule-blocks/${encodeURIComponent(blockId)}`, {
            method: "DELETE"
        });
    }

    async declineRequest(id, reason) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/decline`, {
            method: "PATCH",
            body: JSON.stringify({ reason })
        });
    }

    async listOccurrences(id) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/occurrences`);
    }

    async createRequest(payload) {
        return this.request("/api/service-requests", {
            method: "POST",
            body: JSON.stringify(payload)
        });
    }

    async listTutorRequests({ bucket = "all", modality = "", page = 0, size = 20, signal = undefined } = {}) {
        const params = new URLSearchParams({ bucket, page: String(page), size: String(size) });
        if (modality) params.set("modality", modality);
        return this.request(`/api/tutor/me/requests?${params.toString()}`, {
            ...(signal ? { signal } : {})
        });
    }

    async listVetRequests({ bucket = "all", modality = "", period = "all", specialty = "", status = "", page = 0, size = 20, signal = undefined } = {}) {
        const params = new URLSearchParams({ bucket, period, page: String(page), size: String(size) });
        if (modality) params.set("modality", modality);
        if (specialty) params.set("specialty", specialty);
        if (status) params.set("status", status);
        return this.request(`/api/vet-portal/me/requests?${params.toString()}`, {
            ...(signal ? { signal } : {})
        });
    }

    async getRequestDetail(id) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}`);
    }

    async acceptRequest(id, payload = {}) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/accept`, {
            method: "PATCH",
            body: JSON.stringify(payload)
        });
    }

    async rejectRequest(id, reason = "") {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/reject`, {
            method: "PATCH",
            body: JSON.stringify({ reason })
        });
    }

    async cancelRequest(id, reason = "") {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/cancel`, {
            method: "PATCH",
            body: JSON.stringify({ reason })
        });
    }

    async startCare(id, reason = "") {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/start`, {
            method: "PATCH",
            body: JSON.stringify({ reason })
        });
    }

    async completeCare(id, payload = {}) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/complete`, {
            method: "PATCH",
            body: JSON.stringify(payload)
        });
    }

    async markNoShow(id, reason = "") {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/no-show`, {
            method: "PATCH",
            body: JSON.stringify({ reason })
        });
    }

    // ---- Chat ----
    async listMessages(id, { afterId = null, limit = 50, signal = undefined } = {}) {
        const params = new URLSearchParams({ limit: String(limit) });
        if (afterId) params.set("afterId", String(afterId));
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/messages?${params.toString()}`, {
            ...(signal ? { signal } : {})
        });
    }

    async sendMessage(id, content) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/messages`, {
            method: "POST",
            body: JSON.stringify({ content })
        });
    }

    async markMessagesRead(id) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/messages/read`, {
            method: "PATCH"
        });
    }

    // ---- Travel ----
    async getTravel(id) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/travel`);
    }

    async startTravel(id, payload = {}) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/travel/start`, {
            method: "POST",
            body: JSON.stringify(payload)
        });
    }

    async updateTravelLocation(id, latitude, longitude) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/travel/location`, {
            method: "PATCH",
            body: JSON.stringify({ latitude, longitude })
        });
    }

    async updateTravelEta(id, etaMinutes) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/travel/eta`, {
            method: "PATCH",
            body: JSON.stringify({ etaMinutes })
        });
    }

    async markArrived(id) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/travel/arrived`, {
            method: "PATCH"
        });
    }

    async stopTravelSharing(id) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/travel/stop`, {
            method: "PATCH"
        });
    }

    // ---- Price Adjustments ----
    async listPriceAdjustments(id) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/price-adjustments`);
    }

    async requestPriceAdjustment(id, payload) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/price-adjustments`, {
            method: "POST",
            body: JSON.stringify(payload)
        });
    }

    async approvePriceAdjustment(id, adjustmentId) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/price-adjustments/${encodeURIComponent(adjustmentId)}/approve`, {
            method: "PATCH"
        });
    }

    async rejectPriceAdjustment(id, adjustmentId) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/price-adjustments/${encodeURIComponent(adjustmentId)}/reject`, {
            method: "PATCH"
        });
    }

    // ---- Reviews ----
    async submitReview(id, payload) {
        return this.request(`/api/service-requests/${encodeURIComponent(id)}/reviews`, {
            method: "POST",
            body: JSON.stringify(payload)
        });
    }

    async getPublicVetReviews(vetProfileId) {
        return this.request(`/api/vet-portal/public/profiles/${encodeURIComponent(vetProfileId)}/reviews`);
    }

    async getMyVetReviews() {
        return this.request("/api/vet-portal/me/reviews");
    }

    async getMyTutorReviews() {
        return this.request("/api/tutor/me/reviews");
    }

    // ---- Notifications ----
    async listNotifications({ unreadOnly = false, page = 0, size = 20 } = {}) {
        const params = new URLSearchParams({
            unreadOnly: String(unreadOnly),
            page: String(page),
            size: String(size)
        });
        return this.request(`/api/notifications?${params.toString()}`);
    }

    async markNotificationRead(id) {
        return this.request(`/api/notifications/${encodeURIComponent(id)}/read`, {
            method: "PATCH"
        });
    }

    async markAllNotificationsRead() {
        return this.request("/api/notifications/read-all", {
            method: "PATCH"
        });
    }
}
