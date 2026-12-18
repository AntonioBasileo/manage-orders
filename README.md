# Manage Orders 

**Manage Orders** è un'applicazione basata su Spring Boot e Java progettata per la gestione sicura e scalabile degli ordini. L'applicazione adotta un approccio **event-driven** tramite Kafka e separa nettamente la persistenza dalla comunicazione esterna tramite l'uso di **DTO** e **Mapper**.

## Novita e miglioramenti recenti

Negli ultimi aggiornamenti il progetto e' stato reso piu' modulare e piu' semplice da gestire tra ambienti locali e deploy remoto.

- **Layer DTO e Mapper:** introduzione di `dto` e `mapper` per disaccoppiare entita' JPA, API REST e payload Kafka.
- **Profili Maven/Spring:** separazione dei profili `local` e `remote` con filtraggio risorse Maven per parametrizzare configurazioni e bootstrap.
- **Compatibilita' Docker/MySQL:** tuning di MySQL (incluso `lower_case_table_names=1`) per evitare mismatch di naming con Liquibase in ambienti Linux/container.

## 🛠️ Stack Tecnologico

- **Java 25** & **Spring Boot 4.2.1**
- **Spring Security** (JWT Authentication)
- **Spring Data JPA** (MySQL 8.0)
- **Apache Kafka** (messaggi JSON, retry non bloccanti e Dead Letter Topic)
- **Liquibase** (Database Migration & Versioning)
- **MapStruct / Custom Mappers** (Conversione Entity <-> DTO)
- **Docker & Docker Compose** (Infrastruttura containerizzata)
- **Lombok**

## 🏗️ Architettura del Sistema

L'applicazione segue un flusso asincrono per la creazione degli ordini:

1. **REST Controller:** riceve un `OrderDTO`, di cui contano solo codice e quantità dei prodotti.
2. **Service Layer:** `OrderService` aggiunge l'utente autenticato e pubblica il DTO in JSON su `topic-orders`.
3. **Kafka Consumer:** `CustomKafkaListener` riceve il messaggio e lo affida a `OrderService.saveOrder`.
4. **Persistenza:** utente e prodotti vengono verificati, le scorte (`discount`) scalate e l'ordine salvato su MySQL in un'unica transazione. Le righe dei prodotti restano bloccate fino al termine. Quantità nulle o non positive e prodotti senza prezzo sono rifiutati.

Id, stato, prezzi, IVA e totale inviati dal client sono ignorati: prezzo e IVA vengono dal database, il totale è la somma di prezzo per quantità (l'IVA non è aggiunta) e lo stato iniziale è `CREATED`. `orders.vat` è valorizzata solo se tutti i prodotti hanno la stessa aliquota.

La chiave Kafka del messaggio è salvata in `orders.order_key`, con vincolo di unicità: una riconsegna o un riprocessing dello stesso messaggio non duplica l'ordine e non scala di nuovo le scorte. Due chiamate distinte a `send-order` restano due ordini.

### Struttura Kafka del progetto

| Classe | Responsabilità |
|---|---|
| `config/kafka/KafkaConsumerConfig` | `consumerFactory` e `manageOrdersListenerContainerFactory`, con `ErrorHandlingDeserializer` su chiave e valore |
| `config/kafka/KafkaProducerConfig` | `kafkaTemplate` per l'invio degli ordini e `retryableTopicKafkaTemplate` per retry e DLT |
| `config/kafka/KafkaRetryConfig` | retry non bloccanti con backoff esponenziale, topic di retry e DLT |
| `utility/NonRetryableExceptions` | errori che non vanno ritentati ed errori di infrastruttura |
| `consumer/CustomKafkaListener` | consumo degli ordini e DLT handler |
| `service/DeadLetterService` | riprocessing transazionale del singolo record ed esito dei tentativi |
| `scheduling/DltReprocessingService` | job schedulato sui record in dead letter |
| `health/KafkaListenerContainerHealthIndicator` | health `DOWN` se un listener container è fermo |

Topic e consumer group:

- **Topic principale:** `topic-orders`, proprietà `spring.kafka.topics`.
- **Topic di retry:** `topic-orders-retry-<attesa in ms>` (`-retry-5000`, `-retry-10000`, `-retry-20000`, `-retry-40000`).
- **Dead Letter Topic:** `topic-orders-dlt`.
- **Consumer Group:** `manage-orders`.

```text
Client REST
    |
    v
OderController -> OrderService -> kafkaTemplate
                                       |
                                       v
                              topic-orders (main)
                                       |
                                       v
                   CustomKafkaListener (group: manage-orders)
                |                      |                         |
             successo          errore ritentabile     errore non ritentabile
                |                      |               o messaggio illeggibile
                v                      v                         |
          MySQL (orders)    topic-orders-retry-* (backoff)       |
                                       | tentativi esauriti      |
                                       v                         v
                                   topic-orders-dlt <------------+
                                       |
                                       v
                        DLT handler -> MySQL (manage_orders_dead_letter)
                                       |
                                       v
                        DltReprocessingService (ogni 10 minuti)
```

### Gestione degli errori

- **Errori ritentabili:** fino a 5 tentativi complessivi (`spring.kafka.retry.max-attempts`) sui topic di retry.
- **Errori non ritentabili** (`NonRetryableExceptions`: payload malformato, utente o prodotto inesistente, errori di tipo o di conversione): vanno direttamente in DLT.
- **Database non disponibile per la dead letter:** il record torna sul topic DLT e viene riletto dopo `spring.kafka.dlt.save-failure-backoff-ms` (2 secondi).
- **Messaggi illeggibili:** non bloccano la partizione. Il topic DLT è letto come `byte[]` e il contenuto originale è salvato in Base64 con prefisso `base64:`.

## 🧰 Gestione della dead letter

Il job di riprocessing rilegge i record con `processed = false` e `retry_count` inferiore a `spring.kafka.dlt.reprocessing.max-attempts` (5). Ogni record ha la propria transazione.

- Un errore non ritentabile esaurisce subito i tentativi.
- Un guasto di infrastruttura (database o rete) non consuma tentativi finché il record ha meno di 7 giorni (`infrastructure-max-age`).
- I record `base64:` nascono già esauriti: non sono rileggibili e vanno gestiti a mano.

Record che richiedono un intervento manuale:

```sql
SELECT id, original_key, exception_class, last_reprocessing_error, created_at, dead_letter_message
  FROM `manage-orders`.manage_orders_dead_letter
 WHERE processed = false
   AND retry_count >= 5
 ORDER BY id;
```

Per rimettere in coda i record verificati, dopo aver rimosso la causa dell'errore:

```sql
UPDATE `manage-orders`.manage_orders_dead_letter
   SET retry_count = 0
 WHERE processed = false
   AND id IN (/* id verificati */);
```

## ⚙️ Configurazione Kafka

Le proprietà sono in `src/main/resources/profiles/application-remote.yml`, sotto `spring.kafka`.

| Proprietà | Valore | Significato |
|---|---|---|
| `consumer.concurrency` | `3` | thread consumer per listener |
| `admin.fail-fast` | `true` | l'avvio fallisce se il broker non risponde entro `admin.operation-timeout` |
| `retry.topic-partitions` | `1` | partizioni dei topic di retry e DLT, da allineare al topic principale |
| `retry.topic-replication-factor` | `-1` | usa il default del broker |
| `dlt.reprocessing.interval-ms` | `600000` | intervallo del job di riprocessing |
| `dlt.reprocessing.max-per-run` | `100` | record massimi per esecuzione |

Note operative:

- In ambiente single-broker (es. Docker Desktop/Kubernetes locale) la replica dei topic deve essere coerente con il numero di broker.
- Non è richiesto uno Schema Registry: chiavi testuali e valori JSON (campi in `snake_case`).
- Il riprocessing non ha un lock distribuito: con più repliche dell'applicazione lo stesso record potrebbe essere elaborato due volte.

## 🔐 Sicurezza delle connessioni

### Kafka
L'autenticazione verso il broker è SASL su TLS (`SASL_SSL`, `SCRAM-SHA-512`), comune a consumer, producer e admin e configurata in `spring.kafka.properties`.

| Variabile d'ambiente | Default | Uso |
|---|---|---|
| `KAFKA_USR` | `manage_orders_user` | utenza del broker |
| `KAFKA_PWD` | nessuno | password, obbligatoria con `SASL_SSL`; non può contenere `"` o `\` |
| `KAFKA_SECURITY_PROTOCOL` | `SASL_SSL` | `PLAINTEXT` per un broker senza TLS, ad esempio in locale |
| `KAFKA_SASL_MECHANISM` | `SCRAM-SHA-512` | meccanismo SASL |

Il broker deve esporre un listener `SASL_SSL` (porta da indicare in `SPRING_KAFKA_BOOTSTRAP_SERVERS`) e avere l'utenza SCRAM, con i permessi sui topic di ingresso, retry e DLT e sul consumer group. Senza, l'avvio fallisce con `Could not configure topics`. Se il certificato del broker non è firmato da una CA nota alla JVM, vanno impostati `SPRING_KAFKA_SSL_TRUST_STORE_LOCATION` (es. `file:/certs/truststore.p12`) e `SPRING_KAFKA_SSL_TRUST_STORE_PASSWORD`.

### MySQL
La connessione usa `sslMode=${DB_SSL_MODE:REQUIRED}`: il traffico è cifrato e l'avvio fallisce se il server non offre TLS. `REQUIRED` non verifica il certificato: per farlo si imposta `DB_SSL_MODE=VERIFY_IDENTITY` e si fornisce la CA, aggiungendo i parametri del truststore di Connector/J a `SPRING_DATASOURCE_URL`.

## 🚦 Guida all'avvio

### Prerequisiti
- Docker e Docker Desktop installati.
- Maven 3.9+ o utilizzo del wrapper `./mvnw`.
- Java 25 installato.
- Libreria `it.auth.security:auth-security-starter:0.0.4-SNAPSHOT` nel repository Maven locale.
- Le variabili d'ambiente `DB_PASSWORD`, `JWT_SECRET` (proprietà `jwt.secret`) e `KAFKA_PWD` (vedi [Sicurezza delle connessioni](#-sicurezza-delle-connessioni)).

### Build

```bash
mvn clean package
docker build -t manage-orders-app:latest .
```

L'immagine Docker parte da `eclipse-temurin:25-jdk-noble` ed esegue l'applicazione come utente non root (UID e GID `10001`).
- Postman o un altro client HTTP per testare le API.

### Pipeline CI/CD con GitLab

Il progetto è configurato con una **GitLab CI/CD Pipeline** definita nel file `.gitlab-ci.yml`.
La pipeline è eseguita automaticamente ad ogni push o merge request effettuati sul branch `main` tramite **GitLab Runner**.

#### Struttura della Pipeline
- **Build Stage:** build Maven (senza test) con JDK 25, creazione e push dell'immagine Docker.
- **Deploy Stage:** Deployment automatico su Kubernetes tramite `kubectl`.

#### Configurazione del Runner
I runner GitLab sono configurati per eseguire i job della pipeline in ambienti containerizzati. Assicurati che:
1. Il runner GitLab sia installato e registrato nel progetto.
2. Docker sia disponibile nell'ambiente di esecuzione del runner.
3. Il contesto Kubernetes (`docker-desktop`) sia configurato correttamente.


## 🛡️ API Endpoints & Autenticazione

Tutte le API dell'applicazione (eccetto quelle di registrazione e login) sono protette tramite **JSON Web Token (JWT)**. Per testare le funzionalità, segui questa procedura:

1. **Registrazione:** crea un nuovo account con una richiesta POST a `/auth/register-user`, con il JSON contenente `username` e `password`. La password può essere lunga al massimo 72 byte (limite di BCrypt), altrimenti la risposta è `400 Bad Request`. Il ruolo assegnato è sempre `ROLE_USER`; un eventuale campo `role` viene ignorato. Uno username già in uso restituisce `409 Conflict`.
2. **Login:** Ottieni il token inviando una richiesta GET a `/auth/login` con le medesime credenziali. Il sistema restituirà un JSON contenente il campo `token`.
3. **Autorizzazione:** Copia il token ricevuto e inseriscilo nell'header di ogni richiesta successiva utilizzando la chiave `Authorization` e il prefisso `Bearer ` (es. `Authorization: Bearer <tuo_token_qui>`).

### Creare un amministratore

Aggiungere prodotti è consentito solo a `ROLE_ADMIN`, che si assegna esclusivamente sul database. Dopo la registrazione:

```sql
INSERT INTO `manage-orders`.user_roles (user_id, roles) VALUES ('<username>', 'ROLE_ADMIN');
```

L'utente conserva `ROLE_USER` e deve ripetere il login per ottenere un token con il nuovo ruolo.

Le versioni precedenti permettevano a chiunque di registrarsi come amministratore o di sovrascrivere un account: controllare gli amministratori esistenti e rimuovere quelli non riconosciuti.

```sql
SELECT user_id FROM `manage-orders`.user_roles WHERE roles = 'ROLE_ADMIN';
```

### Aggiornamento del database

Lo schema è gestito solo da Liquibase (Hibernate ha `ddl-auto: none`). Il changelog è `src/main/resources/db/changelog/db.changelog-master.yaml`, che include in ordine di nome tutti gli script SQL di `db/changelog/changes/`:

| Script | Contenuto |
|---|---|
| `001`-`005` | tabelle di utenti e ruoli, prodotti, ordini, dead letter e partizioni (`CREATE TABLE IF NOT EXISTS`: su un database esistente non cambiano nulla) |
| `006` | catalogo iniziale, saltato se era già stato inserito |
| `007`-`008` | colonna `orders.order_key` e vincolo `uk_orders_order_key`, se mancanti |
| `009` | utenti `AppUser` trasformati in `ManageOrdersUser`, altrimenti i loro ordini falliscono |

Un database esistente si aggiorna da solo all'avvio, senza interventi manuali; `MARK_RAN` in `DATABASECHANGELOG` indica un changeset saltato perché non necessario, e le righe dei vecchi changelog XML restano senza effetto.

Per modificare lo schema si aggiunge un nuovo file `NNN-descrizione.sql` (formato `--liquibase formatted sql`, changeset `antonio-basileo:NNN-descrizione-v1`, tabelle con il prefisso `` `${schema}`. ``); gli script già eseguiti non vanno modificati né rinominati.

| Variabile d'ambiente | Default | Uso |
|---|---|---|
| `LIQUIBASE_ENABLED` | `true` | con `false` lo schema va allineato a mano |
| `DB_SCHEMA` | `manage-orders` | schema delle tabelle (l'URL del datasource va cambiato a parte) |

### Elenco Endpoint:

- **Pubblici:**
    - `POST /auth/register-user`: Registrazione nuovo utente.
    - `GET /auth/login`: Autenticazione e rilascio token JWT.

- **Protetti (Richiedono Header Authorization):**
    - `GET /api/products/get-all`: Visualizza il catalogo prodotti (popolato automaticamente da Liquibase).
    - `POST /api/products/add-product`: Aggiunge un nuovo prodotto al catalogo.
    - `POST /api/orders/send-order`: Invia un nuovo ordine (processato in modo asincrono tramite Kafka).
    - `GET /api/orders/my-orders`: Visualizza lo storico ordini dell'utente autenticato.

---
*Sviluppato da Antonio Basileo*