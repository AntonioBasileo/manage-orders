FROM eclipse-temurin:25-jdk-noble

WORKDIR /manage-orders

# Utente non-root
RUN addgroup --system --gid 10001 manage-orders && adduser --system --uid 10001 --ingroup manage-orders manage-orders-user

# Presupponendo che ci sia solo una versione nella cartella target
ARG JAR_FILE=target/*.jar

# Copia il file JAR selezionato nella posizione dell'app
COPY ${JAR_FILE} target/manage-orders-app.jar
COPY ./scripts ./scripts

# Permessi
RUN chown -R manage-orders-user:manage-orders . && \
    chmod +x scripts/entrypoint.sh

# UID numerico: permette a Kubernetes di verificare runAsNonRoot
USER 10001:10001

# Imposta il punto di ingresso per eseguire il JAR
ENTRYPOINT ["./scripts/entrypoint.sh"]