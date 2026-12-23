package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.CareLifecycleDtos.StartTravelRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.TravelSessionResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.UpdateTravelEtaRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.UpdateTravelLocationRequest;
import br.com.buscavet.domain.model.enums.NotificationType;
import br.com.buscavet.domain.model.enums.ServiceModality;
import br.com.buscavet.domain.model.templates.ServiceRequestItem;
import br.com.buscavet.domain.model.templates.ServiceTravelSession;
import br.com.buscavet.domain.model.enums.TravelStatus;
import br.com.buscavet.domain.model.templates.VetProfile;
import br.com.buscavet.domain.port.TravelEstimatorPort;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.ServiceTravelRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotFoundException;

import java.time.Instant;
import java.util.Optional;

@ApplicationScoped
public class ServiceTravelService {
    private final ServiceTravelRepository travelRepository;
    private final ServiceRequestRepository requestRepository;
    private final VetProfileRepository vetProfileRepository;
    private final TravelEstimatorPort travelEstimator;
    private final UserNotificationService notificationService;

    @Inject
    public ServiceTravelService(
            ServiceTravelRepository travelRepository,
            ServiceRequestRepository requestRepository,
            VetProfileRepository vetProfileRepository,
            TravelEstimatorPort travelEstimator,
            UserNotificationService notificationService) {
        this.travelRepository = travelRepository;
        this.requestRepository = requestRepository;
        this.vetProfileRepository = vetProfileRepository;
        this.travelEstimator = travelEstimator;
        this.notificationService = notificationService;
    }

    @Transactional
    public Optional<ServiceTravelSession> initializeEstimateOnAccept(ServiceRequestItem req, VetProfile vetProfile) {
        if (req.modality() != ServiceModality.HOME_VISIT) {
            return Optional.empty();
        }
        if (req.serviceLatitude() == null || req.serviceLongitude() == null) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        TravelEstimatorPort.TravelEstimate est = travelEstimator.estimate(
                vetProfile.latitude(), vetProfile.longitude(),
                req.serviceLatitude(), req.serviceLongitude(),
                now
        );
        ServiceTravelSession saved = travelRepository.save(new ServiceTravelSession(
                null,
                req.id(),
                vetProfile.id(),
                vetProfile.accountId(),
                TravelStatus.NOT_STARTED,
                false,
                vetProfile.latitude(),
                vetProfile.longitude(),
                req.serviceLatitude(),
                req.serviceLongitude(),
                null,
                null,
                est.distanceKm(),
                est.estimatedDurationMinutes(),
                est.etaAt(),
                est.estimationMethod(),
                est.approximate(),
                null,
                null,
                now,
                null
        ));
        return Optional.of(saved);
    }

    public Optional<TravelSessionResponse> getTravelForParticipant(Long accountId, long requestId) {
        ServiceRequestItem req = requestRepository.findRequestById(requestId)
                .orElseThrow(() -> new NotFoundException("Atendimento não encontrado."));
        ensureParticipant(accountId, req);
        return getTravelForRequest(req);
    }

    public Optional<TravelSessionResponse> getTravelForRequest(ServiceRequestItem req) {
        if (req == null || req.modality() != ServiceModality.HOME_VISIT) {
            return Optional.empty();
        }
        boolean exposeCoords = req.status().allowsTravelTracking();
        return travelRepository.findTravelByRequestId(req.id())
                .map(s -> TravelSessionResponse.fromDomain(s, exposeCoords));
    }

    @Transactional
    public TravelSessionResponse startTravel(Long vetAccountId, long requestId, StartTravelRequest payload) {
        ServiceRequestItem req = requireAuthorizedHomeVisitVet(vetAccountId, requestId);
        if (!req.status().allowsTravelTracking()) {
            throw new BadRequestException("O deslocamento só pode ser iniciado para atendimentos domiciliares aceitos ou em andamento.");
        }
        VetProfile vetProfile = vetProfileRepository.findProfileById(req.vetProfileId())
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));

        double originLat = vetProfile.latitude();
        double originLng = vetProfile.longitude();
        boolean shareLocation = payload != null && payload.shareLocation();
        Double currentLat = null;
        Double currentLng = null;
        if (payload != null && payload.currentLat() != null && payload.currentLng() != null) {
            validateCoordinates(payload.currentLat(), payload.currentLng());
            originLat = payload.currentLat();
            originLng = payload.currentLng();
            if (shareLocation) {
                currentLat = payload.currentLat();
                currentLng = payload.currentLng();
            }
        } else if (shareLocation) {
            currentLat = originLat;
            currentLng = originLng;
        }

        Instant now = Instant.now();
        Double destLat = req.serviceLatitude();
        Double destLng = req.serviceLongitude();
        TravelEstimatorPort.TravelEstimate est = (destLat != null && destLng != null)
                ? travelEstimator.estimate(originLat, originLng, destLat, destLng, now)
                : null;

        Optional<ServiceTravelSession> existingOpt = travelRepository.findTravelByRequestId(requestId);
        ServiceTravelSession saved = travelRepository.save(new ServiceTravelSession(
                existingOpt.map(ServiceTravelSession::id).orElse(null),
                requestId,
                vetProfile.id(),
                vetAccountId,
                TravelStatus.EN_ROUTE,
                shareLocation,
                originLat,
                originLng,
                destLat,
                destLng,
                currentLat,
                currentLng,
                est != null ? est.distanceKm() : null,
                est != null ? est.estimatedDurationMinutes() : null,
                est != null ? est.etaAt() : null,
                est != null ? est.estimationMethod() : "HAVERSINE_ESTIMATE",
                est == null || est.approximate(),
                now,
                null,
                now,
                null
        ));

        notificationService.notify(
                req.tutorAccountId(),
                NotificationType.TRAVEL_STARTED,
                requestId,
                "Veterinário a caminho",
                est != null
                        ? "Deslocamento iniciado. Previsão aproximada de " + est.estimatedDurationMinutes() + " min."
                        : "O veterinário iniciou o deslocamento até o endereço do atendimento."
        );
        return TravelSessionResponse.fromDomain(saved, true);
    }

    @Transactional
    public TravelSessionResponse updateLocation(Long vetAccountId, long requestId, UpdateTravelLocationRequest payload) {
        ServiceRequestItem req = requireAuthorizedHomeVisitVet(vetAccountId, requestId);
        if (!req.status().allowsTravelTracking()) {
            throw new BadRequestException("Compartilhamento de localização disponível apenas durante atendimentos domiciliares ativos.");
        }
        if (payload == null || payload.latitude() == null || payload.longitude() == null) {
            throw new BadRequestException("Latitude e longitude válidas são obrigatórias.");
        }
        validateCoordinates(payload.latitude(), payload.longitude());

        ServiceTravelSession existing = travelRepository.findTravelByRequestId(requestId)
                .orElseThrow(() -> new BadRequestException("Inicie o deslocamento antes de compartilhar a posição."));
        if (existing.status() != TravelStatus.EN_ROUTE) {
            throw new BadRequestException("A localização só pode ser atualizada enquanto o profissional está a caminho.");
        }

        Instant now = Instant.now();
        TravelEstimatorPort.TravelEstimate est = (existing.destinationLat() != null && existing.destinationLng() != null)
                ? travelEstimator.estimate(payload.latitude(), payload.longitude(), existing.destinationLat(), existing.destinationLng(), now)
                : null;

        ServiceTravelSession saved = travelRepository.save(new ServiceTravelSession(
                existing.id(),
                existing.requestId(),
                existing.vetProfileId(),
                existing.vetAccountId(),
                TravelStatus.EN_ROUTE,
                true,
                existing.originLat(),
                existing.originLng(),
                existing.destinationLat(),
                existing.destinationLng(),
                payload.latitude(),
                payload.longitude(),
                est != null ? est.distanceKm() : existing.estimatedDistanceKm(),
                est != null ? est.estimatedDurationMinutes() : existing.estimatedDurationMinutes(),
                est != null ? est.etaAt() : existing.etaAt(),
                est != null ? est.estimationMethod() : existing.estimationMethod(),
                est == null || est.approximate(),
                existing.startedAt(),
                existing.arrivedAt(),
                now,
                null
        ));
        return TravelSessionResponse.fromDomain(saved, true);
    }

    @Transactional
    public TravelSessionResponse updateEta(Long vetAccountId, long requestId, UpdateTravelEtaRequest payload) {
        ServiceRequestItem req = requireAuthorizedHomeVisitVet(vetAccountId, requestId);
        if (!req.status().allowsTravelTracking()) {
            throw new BadRequestException("Previsão de chegada disponível apenas para atendimentos domiciliares ativos.");
        }
        ServiceTravelSession existing = travelRepository.findTravelByRequestId(requestId)
                .orElseThrow(() -> new BadRequestException("Inicie o deslocamento antes de atualizar a previsão de chegada."));

        Instant now = Instant.now();
        Instant newEta;
        Integer etaMinutes;
        if (payload != null && payload.etaMinutes() != null) {
            if (payload.etaMinutes() < 1 || payload.etaMinutes() > 360) {
                throw new BadRequestException("A previsão de chegada deve estar entre 1 e 360 minutos.");
            }
            etaMinutes = payload.etaMinutes();
            newEta = now.plusSeconds(etaMinutes * 60L);
        } else if (payload != null && payload.etaAtIso() != null && !payload.etaAtIso().isBlank()) {
            try {
                newEta = Instant.parse(payload.etaAtIso().trim());
            } catch (Exception ex) {
                throw new BadRequestException("Formato de horário estimado inválido (use ISO-8601).");
            }
            etaMinutes = Math.max(1, (int) Math.round((newEta.getEpochSecond() - now.getEpochSecond()) / 60.0));
        } else {
            throw new BadRequestException("Informe etaMinutes ou etaAtIso.");
        }

        ServiceTravelSession saved = travelRepository.save(new ServiceTravelSession(
                existing.id(),
                existing.requestId(),
                existing.vetProfileId(),
                existing.vetAccountId(),
                existing.status() == TravelStatus.NOT_STARTED ? TravelStatus.EN_ROUTE : existing.status(),
                existing.sharingActive(),
                existing.originLat(),
                existing.originLng(),
                existing.destinationLat(),
                existing.destinationLng(),
                existing.currentLat(),
                existing.currentLng(),
                existing.estimatedDistanceKm(),
                etaMinutes,
                newEta,
                "MANUAL_VET_UPDATE",
                true,
                existing.startedAt() != null ? existing.startedAt() : now,
                existing.arrivedAt(),
                now,
                existing.endedAt()
        ));

        notificationService.notify(
                req.tutorAccountId(),
                NotificationType.TRAVEL_ETA_UPDATED,
                requestId,
                "Previsão de chegada atualizada",
                "Nova previsão aproximada de chegada: " + etaMinutes + " min."
        );
        return TravelSessionResponse.fromDomain(saved, true);
    }

    @Transactional
    public TravelSessionResponse markArrived(Long vetAccountId, long requestId) {
        ServiceRequestItem req = requireAuthorizedHomeVisitVet(vetAccountId, requestId);
        if (!req.status().allowsTravelTracking()) {
            throw new BadRequestException("Chegada só pode ser informada durante atendimento domiciliar ativo.");
        }
        ServiceTravelSession existing = travelRepository.findTravelByRequestId(requestId)
                .orElseGet(() -> new ServiceTravelSession(
                        null, requestId, req.vetProfileId(), vetAccountId, TravelStatus.EN_ROUTE, false,
                        null, null, req.serviceLatitude(), req.serviceLongitude(), null, null,
                        null, 0, Instant.now(), "HAVERSINE_ESTIMATE", true, Instant.now(), null, Instant.now(), null
                ));

        Instant now = Instant.now();
        // Privacy: stop live GPS sharing and clear personal current coordinates upon arrival
        ServiceTravelSession saved = travelRepository.save(new ServiceTravelSession(
                existing.id(),
                existing.requestId(),
                existing.vetProfileId(),
                existing.vetAccountId(),
                TravelStatus.ARRIVED,
                false,
                existing.originLat(),
                existing.originLng(),
                existing.destinationLat(),
                existing.destinationLng(),
                null,
                null,
                0.0,
                0,
                now,
                existing.estimationMethod(),
                false,
                existing.startedAt() != null ? existing.startedAt() : now,
                now,
                now,
                now
        ));

        notificationService.notify(
                req.tutorAccountId(),
                NotificationType.TRAVEL_ARRIVED,
                requestId,
                "Veterinário chegou ao local",
                "O profissional informou chegada ao endereço do atendimento."
        );
        return TravelSessionResponse.fromDomain(saved, false);
    }

    @Transactional
    public TravelSessionResponse stopSharing(Long vetAccountId, long requestId) {
        ServiceRequestItem req = requireAuthorizedHomeVisitVet(vetAccountId, requestId);
        ServiceTravelSession existing = travelRepository.findTravelByRequestId(requestId)
                .orElseThrow(() -> new NotFoundException("Sessão de deslocamento não encontrada."));
        Instant now = Instant.now();
        ServiceTravelSession saved = travelRepository.save(new ServiceTravelSession(
                existing.id(),
                existing.requestId(),
                existing.vetProfileId(),
                existing.vetAccountId(),
                existing.status() == TravelStatus.EN_ROUTE ? TravelStatus.ENDED : existing.status(),
                false,
                existing.originLat(),
                existing.originLng(),
                existing.destinationLat(),
                existing.destinationLng(),
                null,
                null,
                existing.estimatedDistanceKm(),
                existing.estimatedDurationMinutes(),
                existing.etaAt(),
                existing.estimationMethod(),
                existing.approximate(),
                existing.startedAt(),
                existing.arrivedAt(),
                now,
                now
        ));
        return TravelSessionResponse.fromDomain(saved, false);
    }

    @Transactional
    public void terminateIfActive(long requestId) {
        travelRepository.findTravelByRequestId(requestId).ifPresent(existing -> {
            if (existing.sharingActive() || existing.currentLat() != null || existing.status() == TravelStatus.EN_ROUTE) {
                Instant now = Instant.now();
                travelRepository.save(new ServiceTravelSession(
                        existing.id(),
                        existing.requestId(),
                        existing.vetProfileId(),
                        existing.vetAccountId(),
                        existing.status() == TravelStatus.ARRIVED ? TravelStatus.ARRIVED : TravelStatus.ENDED,
                        false,
                        existing.originLat(),
                        existing.originLng(),
                        existing.destinationLat(),
                        existing.destinationLng(),
                        null,
                        null,
                        existing.estimatedDistanceKm(),
                        existing.estimatedDurationMinutes(),
                        existing.etaAt(),
                        existing.estimationMethod(),
                        existing.approximate(),
                        existing.startedAt(),
                        existing.arrivedAt(),
                        now,
                        now
                ));
            }
        });
    }

    private ServiceRequestItem requireAuthorizedHomeVisitVet(Long vetAccountId, long requestId) {
        ServiceRequestItem req = requestRepository.findRequestById(requestId)
                .orElseThrow(() -> new NotFoundException("Atendimento não encontrado."));
        Long expectedVetAccount = resolveVetAccountId(req);
        if (expectedVetAccount == null || !expectedVetAccount.equals(vetAccountId)) {
            throw new ForbiddenException("Apenas o veterinário responsável pode atualizar o deslocamento.");
        }
        if (req.modality() != ServiceModality.HOME_VISIT) {
            throw new BadRequestException("Rastreamento de deslocamento não é habilitado para atendimentos em clínica.");
        }
        return req;
    }

    private void ensureParticipant(Long accountId, ServiceRequestItem req) {
        Long vetAccountId = resolveVetAccountId(req);
        boolean isTutor = req.tutorAccountId() != null && req.tutorAccountId().equals(accountId);
        boolean isVet = vetAccountId != null && vetAccountId.equals(accountId);
        if (!isTutor && !isVet) {
            throw new ForbiddenException("Você não tem permissão para acompanhar este atendimento.");
        }
    }

    private Long resolveVetAccountId(ServiceRequestItem req) {
        if (req.vetAccountId() != null) return req.vetAccountId();
        return vetProfileRepository.findProfileById(req.vetProfileId()).map(VetProfile::accountId).orElse(null);
    }

    private static void validateCoordinates(double lat, double lng) {
        if (!Double.isFinite(lat) || !Double.isFinite(lng) || lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0) {
            throw new BadRequestException("Coordenadas geográficas inválidas.");
        }
    }
}
