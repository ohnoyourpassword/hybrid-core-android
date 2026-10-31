#pragma once

#include "api_client.h"
#include "server_model.h"

#include <QMainWindow>
#include <QJsonObject>
#include <QSortFilterProxyModel>

class QCheckBox;
class QComboBox;
class QLabel;
class QLineEdit;
class QListView;
class QListWidget;
class QPlainTextEdit;
class QPushButton;
class QRadioButton;
class QStackedWidget;
class QTimer;
class QSpinBox;

class MainWindow final : public QMainWindow
{
    Q_OBJECT

public:
    explicit MainWindow(QWidget *parent = nullptr);

private slots:
    void refreshProfiles();
    void pingSelectedProfile();
    void importSubscription();
    void toggleConnection();
    void handleOperation(const QString &operation,
                         bool success,
                         const QJsonObject &result,
                         const QString &errorMessage);
    void handleStatus(const QJsonObject &status);
    void updateSelectedProfile(const QModelIndex &current);
    void saveSettings();
    void openSettings();
    void openDashboard();
    void exportBackup();
    void importBackup();
    void refreshSubscriptionList();
    void refreshSelectedSubscription();
    void deleteSelectedSubscription();

private:
    QWidget *createDashboardPage();
    QWidget *createSettingsPage();
    QWidget *createEngineSettingsPage();
    QWidget *createTunSettingsPage();
    QWidget *createGeneralSettingsPage();
    QWidget *createAppearanceSettingsPage();
    QWidget *createLogsSettingsPage();
    QWidget *createDnsSettingsPage();
    QWidget *createRoutingSettingsPage();
    QWidget *createProxySettingsPage();
    QWidget *createSubscriptionsSettingsPage();
    QWidget *createNetworkSettingsPage();
    QWidget *createConnectionSettingsPage();
    QWidget *createAdvancedSettingsPage();
    QWidget *createUpdatesSettingsPage();
    QWidget *createBackupSettingsPage();
    QWidget *createPlaceholderSettingsPage(const QString &title, const QString &description);
    QWidget *makeSettingsCard(const QString &title, const QString &description, QWidget *content);
    void setBusy(bool busy);
    void setConnected(bool connected, const QString &message = {});
    void appendLog(const QString &message);
    QString selectedMode() const;
    QStringList configuredXrayDomains() const;
    void refreshStatus();
    void applySettingsToWidgets(const QJsonObject &settings);
    QJsonObject collectSettingsFromWidgets() const;

    ApiClient api_;
    ServerModel serverModel_;
    QTimer *statusTimer_ = nullptr;

    QStackedWidget *pages_ = nullptr;
    QWidget *dashboardPage_ = nullptr;
    QWidget *settingsPage_ = nullptr;
    QListView *serverList_ = nullptr;
    QSortFilterProxyModel *serverFilter_ = nullptr;
    QLineEdit *serverSearch_ = nullptr;
    QPushButton *pingButton_ = nullptr;
    QLabel *pingStatus_ = nullptr;
    QLineEdit *subscriptionUrl_ = nullptr;
    QLabel *selectedName_ = nullptr;
    QLabel *selectedAddress_ = nullptr;
    QLabel *connectionStatus_ = nullptr;
    QLabel *backendStatus_ = nullptr;
    QPushButton *connectButton_ = nullptr;
    QPushButton *importButton_ = nullptr;
    QPlainTextEdit *logs_ = nullptr;

    QListWidget *settingsNavigation_ = nullptr;
    QStackedWidget *settingsStack_ = nullptr;
    QLineEdit *apiUrlEdit_ = nullptr;
    QRadioButton *singBoxRadio_ = nullptr;
    QRadioButton *xrayRadio_ = nullptr;
    QRadioButton *hybridRadio_ = nullptr;
    QPlainTextEdit *xrayDomainsEdit_ = nullptr;
    QCheckBox *tunCheck_ = nullptr;
    QLineEdit *tunInterfaceEdit_ = nullptr;
    QLineEdit *tunIpv4Edit_ = nullptr;
    QLineEdit *tunIpv6Edit_ = nullptr;
    QSpinBox *tunMtuSpin_ = nullptr;
    QCheckBox *tunAutoRouteCheck_ = nullptr;
    QCheckBox *tunStrictRouteCheck_ = nullptr;
    QCheckBox *tunAutoRedirectCheck_ = nullptr;
    QCheckBox *dnsEnabledCheck_ = nullptr;
    QComboBox *dnsTypeCombo_ = nullptr;
    QLineEdit *dnsServerEdit_ = nullptr;
    QSpinBox *dnsPortSpin_ = nullptr;
    QLineEdit *dnsServerNameEdit_ = nullptr;
    QComboBox *dnsStrategyCombo_ = nullptr;
    QPlainTextEdit *directDomainsEdit_ = nullptr;
    QPlainTextEdit *blockDomainsEdit_ = nullptr;
    QComboBox *proxyListenCombo_ = nullptr;
    QSpinBox *mixedPortSpin_ = nullptr;
    QSpinBox *xrayPortSpin_ = nullptr;
    QCheckBox *allowLanCheck_ = nullptr;
    QComboBox *logLevelCombo_ = nullptr;
    QSpinBox *connectTimeoutSpin_ = nullptr;
    QSpinBox *startTimeoutSpin_ = nullptr;
    QComboBox *appearanceDensityCombo_ = nullptr;
    QSpinBox *appearanceFontSizeSpin_ = nullptr;
    QLineEdit *singBoxPathEdit_ = nullptr;
    QLineEdit *xrayPathEdit_ = nullptr;
    QCheckBox *dnsDisableCacheCheck_ = nullptr;
    QCheckBox *subscriptionUpdateOnStartCheck_ = nullptr;
    QSpinBox *subscriptionUpdateIntervalSpin_ = nullptr;
    QCheckBox *networkAutoDetectCheck_ = nullptr;
    QLineEdit *networkDefaultInterfaceEdit_ = nullptr;
    QComboBox *networkIpv6ModeCombo_ = nullptr;
    QListWidget *subscriptionSettingsList_ = nullptr;
    QLabel *engineInfoLabel_ = nullptr;
    QJsonObject loadedSettings_;

    QString selectedProfileId_;
    bool connected_ = false;
    bool busy_ = false;
};
