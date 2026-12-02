# BuscaVet

Aplicação de busca e cadastro de veterinários, construída com Quarkus, Java 21, Hibernate ORM/Panache, H2 e Leaflet. Especialidades e profissionais de demonstração são carregados na inicialização; o banco em memória é recriado quando a aplicação reinicia.

## Executar localmente

Com Java 21 instalado, inicie o modo de desenvolvimento:

```sh
./mvnw quarkus:dev
```

Abra <http://localhost:8080> para ver o mapa. A geolocalização do navegador precisa de permissão e de um contexto seguro (localhost é permitido); se não estiver disponível, o mapa usa Campinas como região padrão.

## API

- `GET /api/veterinarians` lista todos os veterinários.
- `GET /api/veterinarians?lat=-22.9056&lng=-47.0608&radiusKm=10` filtra e ordena pela distância.
- `GET /api/veterinarians/1` retorna a ficha completa de um veterinário.
- `POST /api/veterinarians` cadastra um veterinário com `nome`, `crmv`, `email`, `telefone` (opcional), `cidade`, `latitude`, `longitude` e uma lista `especialidades` contendo IDs.
- `PUT /api/veterinarians/{id}` atualiza os mesmos campos de um veterinário existente.
- `DELETE /api/veterinarians/{id}` remove o veterinário.
- `GET /api/specialties` lista as especialidades disponíveis para cadastro.
- `GET /api/geocoding/search?q=Campinas` procura um endereço no Brasil e retorna `latitude`, `longitude` e `displayName`.

A especificação OpenAPI fica em <http://localhost:8080/q/openapi> e o Swagger UI em <http://localhost:8080/q/swagger-ui>.

No mapa, use a busca para procurar cidade, bairro ou CEP. Essa busca chama a API Java do BuscaVet, que consulta o Nominatim/OpenStreetMap no backend. O botão de cadastro abre um menu lateral; informe os dados e marque as especialidades. A localização pode ser definida pelo centro do mapa ou escolhendo e arrastando um ponto no mapa.

Exemplo de validação: `curl http://localhost:8080/api/veterinarians` e `curl http://localhost:8080/api/specialties`.

## Testes e pacote

```sh
./mvnw test
./mvnw package
```

O armazenamento é isolado pelas portas `VetRepository` e `SpecialtyRepository`; para substituir o H2 futuramente, implemente essas portas em outro adaptador. O cadastro está disponível nesta etapa; autenticação e restrição administrativa ainda não fazem parte do escopo.
