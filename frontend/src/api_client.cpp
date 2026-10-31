#include "api_client.h"

#include <QJsonDocument>
#include <QJsonParseError>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QTimer>
#include <QUrlQuery>

#include <utility>

ApiClient::ApiClient(QObject *parent)
    : QObject(parent),
      network_(),
      baseUrl_(QStringLiteral("http://127.0.0.1:8765"))
{
}

void ApiClient::setBaseUrl(const QUrl &url)
{
    if (url.isValid() && !url.host().isEmpty()) {
        baseUrl_ = url;
    }
}

QUrl ApiClient::baseUrl() const
{
    return baseUrl_;
}

QUrl ApiClient::endpoint(const QString &path) const
{
    QUrl result = baseUrl_;
    QString root = result.path();
    if (!root.endsWith(QLatin1Char('/'))) {
        root.append(QLatin1Char('/'));
    }
    result.setPath(root + path);
    return result;
}

void ApiClient::send(const QByteArray &method,
                     const QString &path,
                     const QJsonObject &body,
                     Completion completion,
                     int timeoutMs)
{
    QNetworkRequest request(endpoint(path));
    request.setRawHeader(QByteArrayLiteral("Accept"), QByteArrayLiteral("application/json"));
    QNetworkReply *reply = nullptr;
    if (method == QByteArrayLiteral("GET")) {
        reply = network_.get(request);
    } else {
        request.setHeader(QNetworkRequest::ContentTypeHeader, QStringLiteral("application/json"));
        const QByteArray payload = QJsonDocument(body).toJson(QJsonDocument::Compact);
        reply = network_.sendCustomRequest(request, method, payload);
    }
    auto *timeout = new QTimer(reply);
    timeout->setSingleShot(true);
    timeout->setInterval(timeoutMs);
    connect(timeout, &QTimer::timeout, reply, &QNetworkReply::abort);
    timeout->start();
    connect(reply, &QNetworkReply::finished, this, [reply, timeout, completion = std::move(completion)]() mutable {
        timeout->stop();
        const QByteArray responseBytes = reply->readAll();
        const auto networkError = reply->error();
        const QString networkErrorText = reply->errorString();
        const int httpStatus = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        reply->deleteLater();

        QJsonObject object;
        QString error;
        bool success = networkError == QNetworkReply::NoError && httpStatus >= 200 && httpStatus < 300;

        if (!responseBytes.isEmpty()) {
            QJsonParseError parseError;
            const QJsonDocument document = QJsonDocument::fromJson(responseBytes, &parseError);
            if (parseError.error == QJsonParseError::NoError && document.isObject()) {
                object = document.object();
            } else if (success) {
                success = false;
                error = QStringLiteral("Backend вернул некорректный JSON: %1").arg(parseError.errorString());
            }
        }

        if (!success && error.isEmpty()) {
            const QString detail = object.value(QStringLiteral("detail")).toString();
            error = detail.isEmpty() ? networkErrorText : detail;
            if (httpStatus > 0) {
                error = QStringLiteral("HTTP %1: %2").arg(httpStatus).arg(error);
            }
        }

        completion(success, object, error);
    });
}

void ApiClient::checkHealth()
{
    send(QByteArrayLiteral("GET"), QStringLiteral("api/health"), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             const QString message = success
                 ? QStringLiteral("Backend доступен · версия %1").arg(result.value(QStringLiteral("version")).toString())
                 : error;
             emit healthChanged(success, message);
         });
}

void ApiClient::fetchProfiles()
{
    send(QByteArrayLiteral("GET"), QStringLiteral("api/profiles"), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             if (success && result.value(QStringLiteral("profiles")).isArray()) {
                 emit profilesLoaded(result.value(QStringLiteral("profiles")).toArray());
             } else if (!success) {
                 emit operationFinished(QStringLiteral("profiles"), false, {}, error);
             } else {
                 emit operationFinished(QStringLiteral("profiles"), false, {},
                                        QStringLiteral("Backend вернул список профилей в неожиданном формате"));
             }
         });
}

void ApiClient::pingProfile(const QString &profileId)
{
    send(QByteArrayLiteral("GET"), QStringLiteral("api/profiles/%1/ping").arg(profileId), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("ping"), success, result, error);
         });
}

void ApiClient::importSubscription(const QString &url)
{
    send(QByteArrayLiteral("POST"), QStringLiteral("api/subscriptions/import"),
         {{QStringLiteral("url"), url}},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("import"), success, result, error);
         });
}

void ApiClient::connectProfile(const QString &profileId,
                               const QString &mode,
                               const QStringList &xrayDomains,
                               bool enableTun)
{
    QJsonArray domains;
    for (const QString &domain : xrayDomains) {
        const QString normalized = domain.trimmed().toLower();
        if (!normalized.isEmpty()) {
            domains.append(normalized);
        }
    }

    QJsonObject body{
        {QStringLiteral("profile_id"), profileId},
        {QStringLiteral("mode"), mode},
        {QStringLiteral("xray_domains"), domains},
        {QStringLiteral("enable_tun"), enableTun}
    };

    send(QByteArrayLiteral("POST"), QStringLiteral("api/connect"), body,
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("connect"), success, result, error);
         }, 420000);
}

void ApiClient::disconnectEngines()
{
    send(QByteArrayLiteral("POST"), QStringLiteral("api/disconnect"), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("disconnect"), success, result, error);
         });
}

void ApiClient::fetchStatus()
{
    send(QByteArrayLiteral("GET"), QStringLiteral("api/status"), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             if (success) {
                 emit statusLoaded(result);
             } else {
                 emit operationFinished(QStringLiteral("status"), false, {}, error);
             }
         });
}

void ApiClient::fetchSettings()
{
    send(QByteArrayLiteral("GET"), QStringLiteral("api/settings"), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("settings_load"), success, result, error);
         });
}

void ApiClient::updateSettings(const QJsonObject &settings)
{
    send(QByteArrayLiteral("PUT"), QStringLiteral("api/settings"),
         {{QStringLiteral("settings"), settings}},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("settings_save"), success, result, error);
         });
}

void ApiClient::fetchSubscriptions()
{
    send(QByteArrayLiteral("GET"), QStringLiteral("api/subscriptions"), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("subscriptions"), success, result, error);
         });
}

void ApiClient::refreshSubscription(const QString &subscriptionId)
{
    send(QByteArrayLiteral("POST"), QStringLiteral("api/subscriptions/%1/refresh").arg(subscriptionId), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("subscription_refresh"), success, result, error);
         });
}

void ApiClient::deleteSubscription(const QString &subscriptionId)
{
    send(QByteArrayLiteral("DELETE"), QStringLiteral("api/subscriptions/%1").arg(subscriptionId), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("subscription_delete"), success, result, error);
         });
}

void ApiClient::fetchLogs()
{
    send(QByteArrayLiteral("GET"), QStringLiteral("api/logs?limit=500"), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("logs_load"), success, result, error);
         });
}

void ApiClient::fetchEngines()
{
    send(QByteArrayLiteral("GET"), QStringLiteral("api/engines"), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("engines_load"), success, result, error);
         });
}

void ApiClient::exportBackup()
{
    send(QByteArrayLiteral("POST"), QStringLiteral("api/backup/export"), {},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("backup_export"), success, result, error);
         });
}

void ApiClient::importBackup(const QJsonObject &backup)
{
    send(QByteArrayLiteral("POST"), QStringLiteral("api/backup/import"),
         {{QStringLiteral("backup"), backup}},
         [this](bool success, const QJsonObject &result, const QString &error) {
             emit operationFinished(QStringLiteral("backup_import"), success, result, error);
         });
}
