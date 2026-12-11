# Guia de Implantação do Rate Limiting Distribuído com Redis — BuscaVet

Este documento descreve a arquitetura, a configuração operacional e a política de falhas do adaptador distribuído [`RedisSlidingWindowRateLimiter`](../../src/main/java/br/com/buscavet/infrastructure/security/RedisSlidingWindowRateLimiter.java) (`BV-SEC-010`).

---

## 1. Arquitetura e Atomicidade

O BuscaVet preserva a porta hexagonal [`RateLimiter`](../../src/main/java/br/com/buscavet/domain/repository/RateLimiter.java), alternando o adaptador via [`RateLimiterProducer`](../../src/main/java/br/com/buscavet/infrastructure/security/RateLimiterProducer.java):

- **`memory`** (`SlidingWindowRateLimiter`): padrão apenas para `%dev`, `%test` ou implantações explicitamente de instância única.
- **`redis`** (`RedisSlidingWindowRateLimiter`): obrigatório para implantações multi-instância em produção.

### Garantias técnicas do adaptador Redis
1. **Execução atômica via Lua (`EVAL`):** `ZREMRANGEBYSCORE` + `ZCARD` + `ZRANGE` + `ZADD` + `PEXPIRE` executam em uma única operação indivisível no servidor Redis, eliminando condições de corrida (*race conditions*) entre réplicas concorrentes.
2. **Controle de memória com TTL:** toda chave recebe `PEXPIRE` igual à janela configurada (60s), evitando crescimento ilimitado de memória.
3. **Higiene de chaves (Privacidade):** nenhuma chave armazena IPs, e-mails ou tokens em texto puro. Formato utilizado:
   `buscavet:rl:<bucket>:<sha256_24chars>`
4. **Sem fallback silencioso em produção:** quando `BUSCAVET_RATELIMIT_BACKEND=redis`, [`RateLimiterProducer#validateRedisConfig`](../../src/main/java/br/com/buscavet/infrastructure/security/RateLimiterProducer.java) falha imediatamente no startup (*fail-fast*) se `BUSCAVET_REDIS_URL` estiver ausente ou inválido.

---

## 2. Política de Indisponibilidade (Fail-Closed vs Fail-Open)

Quando o Redis fica temporariamente inacessível durante a execução:

| Bucket / Rotas | Política | Resposta HTTP | Justificativa de Segurança |
| :--- | :---: | :---: | :--- |
| **`auth`** (`POST /api/auth/login`, `/register`) | **FAIL-CLOSED** | `503 Service Unavailable` + `Retry-After: 5` | Impede que um atacante derrube o Redis (ou explore falha transitória) para executar força bruta / *credential stuffing* sem limite. |
| **`admin-reload`** (`POST /api/establishments/reload`) | **FAIL-CLOSED** | `503 Service Unavailable` + `Retry-After: 5` | Protege a operação administrativa custosa contra DoS durante falhas de infraestrutura. |
| **`geocoding`** (`GET /api/geocoding/search`) | **FAIL-OPEN** *(com log `ERROR`)* | Requisição permitida (protegida pelo cache local TTL 30 min) | Preserva a busca pública no mapa em caso de degradação breve do Redis. |
| **`service-requests`** (`POST /api/vet-portal/public/.../service-requests`) | Configurável *(padrão FAIL-OPEN; incluir em `BUSCAVET_RATELIMIT_FAIL_CLOSED_BUCKETS` se desejado)* | Configurável | Permite priorizar disponibilidade ou proteção anti-spam conforme perfil de tráfego. |

---

## 3. Variáveis de Ambiente Recomendadas (Produção)

```dotenv
# Ativa backend distribuído Redis (sem fallback silencioso)
BUSCAVET_RATELIMIT_ENABLED=true
BUSCAVET_RATELIMIT_BACKEND=redis
BUSCAVET_RATELIMIT_FAIL_CLOSED_BUCKETS=auth,admin-reload

# Conexão Redis com TLS (rediss://) e credenciais gerenciadas via Secret Manager
BUSCAVET_REDIS_URL=rediss://default:<SENHA_FORTE>@<HOST_REDIS>:6379
BUSCAVET_REDIS_TIMEOUT=2s
BUSCAVET_REDIS_RECONNECT_ATTEMPTS=3
BUSCAVET_REDIS_RECONNECT_INTERVAL=1s

# Limites por minuto
# buscavet.ratelimit.auth-per-minute=15
# buscavet.ratelimit.service-requests-per-minute=10
# buscavet.ratelimit.geocoding-per-minute=30
# buscavet.ratelimit.admin-reload-per-minute=3
```

---

## 4. Health Check e Monitoramento

O endpoint de prontidão **`GET /q/health/ready`** inclui o check `buscavet-rate-limiter` ([`RedisRateLimiterHealthCheck`](../../src/main/java/br/com/buscavet/infrastructure/security/RedisRateLimiterHealthCheck.java)):
- Em modo `redis`, executa `PING` e reporta `status: "DOWN"` se o Redis estiver inacessível.
- Alertar imediatamente a equipe de operações ao detectar `RATELIMIT_REDIS_UNAVAILABLE` ou `RATELIMIT_REDIS_HEALTH_DOWN` nos logs.

---

## 5. Recomendações de Provisionamento Redis

- Utilizar Redis 7+ gerenciado com **TLS obrigatório (`rediss://`)**, senha forte/ACL dedicada (comandos mínimos: `EVAL`, `EVALSHA`, `ZADD`, `ZCARD`, `ZRANGE`, `ZREMRANGEBYSCORE`, `PEXPIRE`, `PING`) e rede privada (sem exposição pública à internet).
- Configurar `maxmemory-policy volatile-ttl` ou `allkeys-lru` compatível com chaves com TTL curto.
