#pragma once

#include <QObject>
#include <QJsonArray>
#include <QJsonObject>
#include <QNetworkAccessManager>
#include <QUrl>
#include <QStringList>

#include <functional>

class ApiClient final : public QObject
{
    Q_OBJECT

public:
    explicit ApiClient(QObject *parent = nullptr);

    void setBaseUrl(const QUrl &url);
    QUrl baseUrl() const;

    void checkHealth();
    void fetchProfiles();
    void pingProfile(const QString &profileId);
    void importSubscription(const QString &url);
    void connectProfile(const QString &profileId,
                        const QString &mode,
                        const QStringList &xrayDomains,
                        bool enableTun);
    void disconnectEngines();
    void fetchStatus();
    void fetchSettings();
    void updateSettings(const QJsonObject &settings);
    void fetchSubscriptions();
    void refreshSubscription(const QString &subscriptionId);
    void deleteSubscription(const QString &subscriptionId);
    void fetchLogs();
    void fetchEngines();
    void exportBackup();
    void importBackup(const QJsonObject &backup);

signals:
    void healthChanged(bool available, const QString &message);
    void profilesLoaded(const QJsonArray &profiles);
    void operationFinished(const QString &operation,
                           bool success,
                           const QJsonObject &result,
                           const QString &errorMessage);
    void statusLoaded(const QJsonObject &status);

private:
    using Completion = std::function<void(bool, const QJsonObject &, const QString &)>;

    void send(const QByteArray &method,
              const QString &path,
              const QJsonObject &body,
              Completion completion,
              int timeoutMs = 30000);
    QUrl endpoint(const QString &path) const;

    QNetworkAccessManager network_;
    QUrl baseUrl_;
};
