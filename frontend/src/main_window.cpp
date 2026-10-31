#include "main_window.h"

#include <QApplication>
#include <QButtonGroup>
#include <QCheckBox>
#include <QComboBox>
#include <QFile>
#include <QFileDialog>
#include <QJsonArray>
#include <QJsonDocument>
#include <QFrame>
#include <QFormLayout>
#include <QFont>
#include <QHBoxLayout>
#include <QHeaderView>
#include <QItemSelectionModel>
#include <QLabel>
#include <QLineEdit>
#include <QListView>
#include <QListWidget>
#include <QMessageBox>
#include <QPlainTextEdit>
#include <QPushButton>
#include <QRegularExpression>
#include <QAbstractItemView>
#include <QRadioButton>
#include <QScrollArea>
#include <QSpinBox>
#include <QSettings>
#include <QStackedWidget>
#include <QTimer>
#include <QVBoxLayout>
#include <QWidget>

namespace {

QString applicationStyle()
{
    return QStringLiteral(R"(
        QWidget {
            background: #0a0a0a;
            color: #f4f4f4;
            font-family: "Segoe UI", "Inter", sans-serif;
            font-size: 10pt;
        }
        QLabel#muted { color: #888888; }
        QLabel#pageTitle { font-size: 18pt; font-weight: 600; }
        QLabel#sectionTitle { color: #bdbdbd; font-size: 9pt; font-weight: 600; letter-spacing: 1px; }
        QFrame#panel { background: #111111; border: 1px solid #252525; border-radius: 14px; }
        QFrame#separator { background: #252525; max-width: 1px; }
        QLineEdit, QPlainTextEdit {
            background: #111111;
            border: 1px solid #2a2a2a;
            border-radius: 8px;
            padding: 10px 12px;
            selection-background-color: #eeeeee;
            selection-color: #101010;
        }
        QLineEdit:focus, QPlainTextEdit:focus { border: 1px solid #888888; }
        QPushButton {
            background: #191919;
            border: 1px solid #303030;
            border-radius: 8px;
            padding: 9px 15px;
            color: #eeeeee;
        }
        QPushButton:hover { background: #242424; border-color: #555555; }
        QPushButton:pressed { background: #303030; }
        QPushButton:disabled { color: #555555; background: #111111; border-color: #222222; }
        QPushButton#primary { background: #f2f2f2; color: #080808; border: 1px solid #f2f2f2; font-weight: 700; }
        QPushButton#primary:hover { background: #d8d8d8; }
        QPushButton#connectButton { background: #f3f3f3; color: #080808; border: 2px solid #f3f3f3; border-radius: 74px; font-size: 11pt; font-weight: 700; }
        QPushButton#connectButton:disabled { background: #555555; border-color: #555555; color: #aaaaaa; }
        QListView, QListWidget { background: transparent; border: none; outline: none; }
        QListView::item { background: #111111; border: 1px solid #242424; border-radius: 9px; padding: 13px; margin: 4px 0; }
        QListView::item:selected { background: #202020; border: 1px solid #777777; color: #ffffff; }
        QListWidget::item { padding: 11px 12px; border-radius: 7px; color: #aaaaaa; }
        QListWidget::item:selected { background: #242424; color: #ffffff; }
        QRadioButton, QCheckBox { spacing: 9px; }
        QRadioButton::indicator, QCheckBox::indicator { width: 16px; height: 16px; }
        QRadioButton::indicator { border: 1px solid #666666; border-radius: 9px; background: #111111; }
        QRadioButton::indicator:checked { border: 5px solid #eeeeee; background: #111111; }
        QCheckBox::indicator { border: 1px solid #666666; border-radius: 4px; background: #111111; }
        QCheckBox::indicator:checked { background: #eeeeee; border: 1px solid #eeeeee; }
        QScrollBar:vertical { background: #0a0a0a; width: 9px; margin: 0; }
        QScrollBar::handle:vertical { background: #393939; min-height: 25px; border-radius: 4px; }
        QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical { height: 0; }
    )");
}

QLabel *makeMutedLabel(const QString &text)
{
    auto *label = new QLabel(text);
    label->setObjectName(QStringLiteral("muted"));
    label->setWordWrap(true);
    return label;
}

QFrame *makePanel()
{
    auto *panel = new QFrame;
    panel->setObjectName(QStringLiteral("panel"));
    return panel;
}

}

MainWindow::MainWindow(QWidget *parent)
    : QMainWindow(parent),
      api_(),
      serverModel_()
{
    setWindowTitle(QStringLiteral("Hybrid Core"));
    setMinimumSize(940, 620);
    resize(1180, 760);
    setStyleSheet(applicationStyle());

    auto *central = new QWidget;
    auto *root = new QVBoxLayout(central);
    root->setContentsMargins(26, 22, 26, 22);
    root->setSpacing(18);

    auto *header = new QHBoxLayout;
    auto *brand = new QLabel(QStringLiteral("HYBRID CORE"));
    brand->setStyleSheet(QStringLiteral("font-size: 15pt; font-weight: 800; letter-spacing: 2px;"));
    auto *brandSubtitle = makeMutedLabel(QStringLiteral("PRIVATE CONNECTION"));
    brandSubtitle->setStyleSheet(QStringLiteral("font-size: 8pt; letter-spacing: 1px;"));
    auto *brandColumn = new QVBoxLayout;
    brandColumn->setSpacing(2);
    brandColumn->addWidget(brand);
    brandColumn->addWidget(brandSubtitle);
    header->addLayout(brandColumn);
    header->addStretch();

    backendStatus_ = makeMutedLabel(QStringLiteral("Backend: проверка..."));
    header->addWidget(backendStatus_);
    auto *settingsButton = new QPushButton(QStringLiteral("Настройки"));
    settingsButton->setMinimumWidth(112);
    connect(settingsButton, &QPushButton::clicked, this, &MainWindow::openSettings);
    header->addWidget(settingsButton);
    root->addLayout(header);

    auto *separator = new QFrame;
    separator->setObjectName(QStringLiteral("separator"));
    separator->setFixedHeight(1);
    separator->setStyleSheet(QStringLiteral("background: #252525; border: none;"));
    root->addWidget(separator);

    pages_ = new QStackedWidget;
    dashboardPage_ = createDashboardPage();
    settingsPage_ = createSettingsPage();
    pages_->addWidget(dashboardPage_);
    pages_->addWidget(settingsPage_);
    root->addWidget(pages_, 1);
    setCentralWidget(central);

    connect(&api_, &ApiClient::profilesLoaded, this, [this](const QJsonArray &profiles) {
        const QString previousId = selectedProfileId_;
        serverModel_.setProfiles(profiles);
        QModelIndex selected;
        for (int row = 0; row < serverModel_.rowCount(); ++row) {
            const QModelIndex source = serverModel_.index(row, 0);
            if (serverModel_.profileAt(row).value(QStringLiteral("id")).toString() == previousId) {
                selected = serverFilter_->mapFromSource(source);
                break;
            }
        }
        if (!selected.isValid() && serverModel_.rowCount() > 0) {
            selected = serverFilter_->mapFromSource(serverModel_.index(0, 0));
        }
        if (selected.isValid()) {
            serverList_->setCurrentIndex(selected);
        } else {
            serverList_->clearSelection();
            updateSelectedProfile(QModelIndex());
        }
        appendLog(QStringLiteral("Список серверов обновлён: %1 профилей").arg(profiles.size()));
    });
    connect(&api_, &ApiClient::healthChanged, this, [this](bool available, const QString &message) {
        backendStatus_->setText(available ? QStringLiteral("● Backend online") : QStringLiteral("● Backend offline"));
        backendStatus_->setToolTip(message);
        backendStatus_->setStyleSheet(available ? QStringLiteral("color: #dddddd;") : QStringLiteral("color: #888888;"));
        if (!available) {
            appendLog(QStringLiteral("Backend недоступен: %1").arg(message));
        }
    });
    connect(&api_, &ApiClient::operationFinished, this, &MainWindow::handleOperation);
    connect(&api_, &ApiClient::statusLoaded, this, &MainWindow::handleStatus);

    statusTimer_ = new QTimer(this);
    statusTimer_->setInterval(3000);
    connect(statusTimer_, &QTimer::timeout, this, &MainWindow::refreshStatus);
    statusTimer_->start();

    const QSettings settings;
    api_.setBaseUrl(QUrl(settings.value(QStringLiteral("backend/url"),
                                       QStringLiteral("http://127.0.0.1:8765")).toString()));
    QFont savedFont = QApplication::font();
    savedFont.setPointSize(settings.value(QStringLiteral("appearance/fontSize"), 10).toInt());
    QApplication::setFont(savedFont);
    if (serverList_) {
        serverList_->setSpacing(settings.value(QStringLiteral("appearance/density"), QStringLiteral("comfortable")).toString() == QStringLiteral("compact") ? 1 : 3);
    }
    api_.checkHealth();
    api_.fetchSettings();
    api_.fetchSubscriptions();
    api_.fetchEngines();
    refreshProfiles();
    refreshStatus();
}

QWidget *MainWindow::createDashboardPage()
{
    auto *page = new QWidget;
    auto *layout = new QHBoxLayout(page);
    layout->setContentsMargins(0, 4, 0, 0);
    layout->setSpacing(20);

    auto *leftPanel = makePanel();
    leftPanel->setMinimumWidth(350);
    leftPanel->setMaximumWidth(460);
    auto *leftLayout = new QVBoxLayout(leftPanel);
    leftLayout->setContentsMargins(18, 18, 18, 18);
    leftLayout->setSpacing(12);

    auto *serversHeader = new QHBoxLayout;
    auto *serversTitle = new QLabel(QStringLiteral("СЕРВЕРЫ"));
    serversTitle->setObjectName(QStringLiteral("sectionTitle"));
    serversHeader->addWidget(serversTitle);
    serversHeader->addStretch();
    auto *refreshButton = new QPushButton(QStringLiteral("Обновить"));
    refreshButton->setObjectName(QStringLiteral("secondary"));
    connect(refreshButton, &QPushButton::clicked, this, &MainWindow::refreshProfiles);
    serversHeader->addWidget(refreshButton);
    leftLayout->addLayout(serversHeader);

    serverSearch_ = new QLineEdit;
    serverSearch_->setPlaceholderText(QStringLiteral("Поиск серверов"));
    leftLayout->addWidget(serverSearch_);

    auto *importRow = new QHBoxLayout;
    subscriptionUrl_ = new QLineEdit;
    subscriptionUrl_->setPlaceholderText(QStringLiteral("Ссылка на VPN-подписку"));
    importButton_ = new QPushButton(QStringLiteral("Добавить"));
    importButton_->setObjectName(QStringLiteral("primary"));
    connect(importButton_, &QPushButton::clicked, this, &MainWindow::importSubscription);
    connect(subscriptionUrl_, &QLineEdit::returnPressed, this, &MainWindow::importSubscription);
    importRow->addWidget(subscriptionUrl_, 1);
    importRow->addWidget(importButton_);
    leftLayout->addLayout(importRow);

    serverList_ = new QListView;
    serverFilter_ = new QSortFilterProxyModel(this);
    serverFilter_->setSourceModel(&serverModel_);
    serverFilter_->setFilterCaseSensitivity(Qt::CaseInsensitive);
    serverFilter_->setFilterRole(Qt::DisplayRole);
    serverList_->setModel(serverFilter_);
    serverList_->setUniformItemSizes(false);
    serverList_->setSpacing(3);
    serverList_->setWordWrap(true);
    serverList_->setEditTriggers(QAbstractItemView::NoEditTriggers);
    connect(serverList_->selectionModel(), &QItemSelectionModel::currentChanged,
            this, &MainWindow::updateSelectedProfile);
    connect(serverSearch_, &QLineEdit::textChanged, serverFilter_, &QSortFilterProxyModel::setFilterFixedString);
    leftLayout->addWidget(serverList_, 1);

    auto *pingRow = new QHBoxLayout;
    pingButton_ = new QPushButton(QStringLiteral("Проверить задержку"));
    pingButton_->setEnabled(false);
    pingStatus_ = makeMutedLabel(QStringLiteral("Задержка не проверена"));
    connect(pingButton_, &QPushButton::clicked, this, &MainWindow::pingSelectedProfile);
    pingRow->addWidget(pingButton_);
    pingRow->addWidget(pingStatus_, 1);
    leftLayout->addLayout(pingRow);

    auto *tip = makeMutedLabel(QStringLiteral("Добавьте ссылку подписки, затем выберите сервер для подключения."));
    tip->setStyleSheet(QStringLiteral("font-size: 9pt;"));
    leftLayout->addWidget(tip);
    layout->addWidget(leftPanel, 4);

    auto *rightPanel = makePanel();
    auto *rightLayout = new QVBoxLayout(rightPanel);
    rightLayout->setContentsMargins(28, 28, 28, 28);
    rightLayout->setSpacing(14);
    rightLayout->addStretch(1);

    auto *statusCaption = new QLabel(QStringLiteral("СОЕДИНЕНИЕ"));
    statusCaption->setObjectName(QStringLiteral("sectionTitle"));
    statusCaption->setAlignment(Qt::AlignCenter);
    rightLayout->addWidget(statusCaption);

    connectButton_ = new QPushButton(QStringLiteral("CONNECT"));
    connectButton_->setObjectName(QStringLiteral("connectButton"));
    connectButton_->setFixedSize(148, 148);
    connectButton_->setCursor(Qt::PointingHandCursor);
    connectButton_->setEnabled(false);
    connect(connectButton_, &QPushButton::clicked, this, &MainWindow::toggleConnection);
    auto *buttonRow = new QHBoxLayout;
    buttonRow->addStretch();
    buttonRow->addWidget(connectButton_);
    buttonRow->addStretch();
    rightLayout->addLayout(buttonRow);

    connectionStatus_ = new QLabel(QStringLiteral("Не подключено"));
    connectionStatus_->setAlignment(Qt::AlignCenter);
    connectionStatus_->setStyleSheet(QStringLiteral("font-size: 13pt; font-weight: 600; margin-top: 5px;"));
    rightLayout->addWidget(connectionStatus_);

    selectedName_ = new QLabel(QStringLiteral("Сервер не выбран"));
    selectedName_->setAlignment(Qt::AlignCenter);
    selectedName_->setStyleSheet(QStringLiteral("font-size: 12pt;"));
    rightLayout->addWidget(selectedName_);
    selectedAddress_ = makeMutedLabel(QStringLiteral("Выберите сервер в списке слева"));
    selectedAddress_->setAlignment(Qt::AlignCenter);
    rightLayout->addWidget(selectedAddress_);

    rightLayout->addStretch(1);
    layout->addWidget(rightPanel, 6);
    return page;
}

QWidget *MainWindow::createSettingsPage()
{
    auto *page = new QWidget;
    auto *outer = new QVBoxLayout(page);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->setSpacing(14);

    auto *toolbar = new QHBoxLayout;
    auto *backButton = new QPushButton(QStringLiteral("← Главная"));
    connect(backButton, &QPushButton::clicked, this, &MainWindow::openDashboard);
    toolbar->addWidget(backButton);
    auto *title = new QLabel(QStringLiteral("Настройки"));
    title->setObjectName(QStringLiteral("pageTitle"));
    toolbar->addWidget(title);
    toolbar->addStretch();
    auto *saveButton = new QPushButton(QStringLiteral("Сохранить"));
    saveButton->setObjectName(QStringLiteral("primary"));
    connect(saveButton, &QPushButton::clicked, this, &MainWindow::saveSettings);
    toolbar->addWidget(saveButton);
    outer->addLayout(toolbar);

    auto *body = new QHBoxLayout;
    body->setSpacing(16);
    settingsNavigation_ = new QListWidget;
    settingsNavigation_->setFixedWidth(205);
    settingsNavigation_->addItems({
        QStringLiteral("Engine Manager"), QStringLiteral("General"), QStringLiteral("Appearance"),
        QStringLiteral("TUN"), QStringLiteral("DNS"), QStringLiteral("Routing"),
        QStringLiteral("Proxy"), QStringLiteral("Subscriptions"), QStringLiteral("Network"),
        QStringLiteral("Connection"), QStringLiteral("Advanced"), QStringLiteral("Logs"),
        QStringLiteral("Updates"), QStringLiteral("Backup")
    });

    settingsStack_ = new QStackedWidget;
    auto addScrollableSettingsPage = [this](QWidget *content) {
        auto *scroll = new QScrollArea;
        scroll->setWidgetResizable(true);
        scroll->setFrameShape(QFrame::NoFrame);
        scroll->setWidget(content);
        settingsStack_->addWidget(scroll);
    };
    addScrollableSettingsPage(createEngineSettingsPage());
    addScrollableSettingsPage(createGeneralSettingsPage());
    addScrollableSettingsPage(createAppearanceSettingsPage());
    addScrollableSettingsPage(createTunSettingsPage());
    addScrollableSettingsPage(createDnsSettingsPage());
    addScrollableSettingsPage(createRoutingSettingsPage());
    addScrollableSettingsPage(createProxySettingsPage());
    addScrollableSettingsPage(createSubscriptionsSettingsPage());
    addScrollableSettingsPage(createNetworkSettingsPage());
    addScrollableSettingsPage(createConnectionSettingsPage());
    addScrollableSettingsPage(createAdvancedSettingsPage());
    addScrollableSettingsPage(createLogsSettingsPage());
    addScrollableSettingsPage(createUpdatesSettingsPage());
    addScrollableSettingsPage(createBackupSettingsPage());

    connect(settingsNavigation_, &QListWidget::currentRowChanged,
            settingsStack_, &QStackedWidget::setCurrentIndex);
    settingsNavigation_->setCurrentRow(0);

    body->addWidget(settingsNavigation_);
    body->addWidget(settingsStack_, 1);
    outer->addLayout(body, 1);
    return page;
}

QWidget *MainWindow::makeSettingsCard(const QString &title,
                                      const QString &description,
                                      QWidget *content)
{
    auto *card = makePanel();
    auto *layout = new QVBoxLayout(card);
    layout->setContentsMargins(20, 18, 20, 18);
    layout->setSpacing(12);
    auto *heading = new QLabel(title);
    heading->setStyleSheet(QStringLiteral("font-size: 12pt; font-weight: 700;"));
    layout->addWidget(heading);
    layout->addWidget(makeMutedLabel(description));
    if (content) {
        layout->addWidget(content);
    }
    return card;
}

QWidget *MainWindow::createEngineSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(16);

    auto *heading = new QLabel(QStringLiteral("Engine Manager"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);

    auto *engineChoices = new QWidget;
    auto *choicesLayout = new QVBoxLayout(engineChoices);
    choicesLayout->setContentsMargins(0, 0, 0, 0);
    choicesLayout->setSpacing(13);
    auto *group = new QButtonGroup(this);

    singBoxRadio_ = new QRadioButton(QStringLiteral("sing-box"));
    xrayRadio_ = new QRadioButton(QStringLiteral("Xray-core"));
    hybridRadio_ = new QRadioButton(QStringLiteral("Hybrid"));
    group->addButton(singBoxRadio_);
    group->addButton(xrayRadio_);
    group->addButton(hybridRadio_);

    auto addChoice = [choicesLayout](QRadioButton *radio, const QString &description) {
        auto *row = new QWidget;
        auto *rowLayout = new QVBoxLayout(row);
        rowLayout->setContentsMargins(0, 0, 0, 0);
        rowLayout->setSpacing(4);
        rowLayout->addWidget(radio);
        auto *detail = makeMutedLabel(description);
        detail->setContentsMargins(25, 0, 0, 0);
        rowLayout->addWidget(detail);
        choicesLayout->addWidget(row);
    };

    addChoice(singBoxRadio_, QStringLiteral("Режим по умолчанию. Весь трафик обрабатывает sing-box."));
    addChoice(xrayRadio_, QStringLiteral("Использовать Xray-core. При включённом TUN sing-box запускается только как TUN/SOCKS-адаптер."));
    addChoice(hybridRadio_, QStringLiteral("Оба движка работают совместно: sing-box маршрутизирует выбранные домены в Xray через локальный SOCKS5."));
    layout->addWidget(makeSettingsCard(QStringLiteral("Режим движка"),
                                       QStringLiteral("Выберите сетевой движок, который будет использоваться при следующем подключении."),
                                       engineChoices));

    auto *hybridContent = new QWidget;
    auto *hybridLayout = new QVBoxLayout(hybridContent);
    hybridLayout->setContentsMargins(0, 0, 0, 0);
    hybridLayout->setSpacing(8);
    hybridLayout->addWidget(new QLabel(QStringLiteral("Домены, направляемые через Xray")));
    xrayDomainsEdit_ = new QPlainTextEdit;
    xrayDomainsEdit_->setPlaceholderText(QStringLiteral("example.org\nexample.net"));
    xrayDomainsEdit_->setMaximumHeight(105);
    hybridLayout->addWidget(xrayDomainsEdit_);
    hybridLayout->addWidget(makeMutedLabel(QStringLiteral("Указывайте по одному домену на строку. Остальные соединения обрабатывает sing-box. Xray и sing-box должны оба поддерживать выбранный протокол. Каждое соединение целиком закрепляется за одним движком.")));
    layout->addWidget(makeSettingsCard(QStringLiteral("Hybrid routing"),
                                       QStringLiteral("Распределение выполняется по целым соединениям, соответствующим доменным правилам. Один поток не делится между ядрами. Это не динамическая балансировка 50/50."),
                                       hybridContent));

    auto *pathsContent = new QWidget;
    auto *pathsLayout = new QVBoxLayout(pathsContent);
    pathsLayout->setContentsMargins(0, 0, 0, 0);
    auto addEnginePathRow = [this, pathsLayout](const QString &title, QLineEdit *&field, const QString &caption) {
        auto *row = new QWidget;
        auto *rowLayout = new QVBoxLayout(row);
        rowLayout->setContentsMargins(0, 0, 0, 0);
        rowLayout->addWidget(new QLabel(title));
        auto *line = new QHBoxLayout;
        field = new QLineEdit;
        field->setPlaceholderText(caption);
        auto *browse = new QPushButton(QStringLiteral("Выбрать"));
        connect(browse, &QPushButton::clicked, this, [this, field]() {
            const QString path = QFileDialog::getOpenFileName(this, QStringLiteral("Выбрать исполняемый файл"));
            if (!path.isEmpty()) field->setText(path);
        });
        line->addWidget(field, 1);
        line->addWidget(browse);
        rowLayout->addLayout(line);
        pathsLayout->addWidget(row);
    };
    addEnginePathRow(QStringLiteral("sing-box executable"), singBoxPathEdit_, QStringLiteral("Использовать PATH или SING_BOX_BIN"));
    addEnginePathRow(QStringLiteral("Xray executable"), xrayPathEdit_, QStringLiteral("Использовать PATH или XRAY_BIN"));
    layout->addWidget(makeSettingsCard(QStringLiteral("Engine binaries"),
                                       QStringLiteral("Можно указать конкретные исполняемые файлы. Пустое поле означает поиск через PATH или переменные окружения."),
                                       pathsContent));

    layout->addStretch();

    const QSettings settings;
    const QString mode = settings.value(QStringLiteral("engine/mode"), QStringLiteral("sing-box")).toString();
    if (mode == QStringLiteral("xray")) {
        xrayRadio_->setChecked(true);
    } else if (mode == QStringLiteral("hybrid")) {
        hybridRadio_->setChecked(true);
    } else {
        singBoxRadio_->setChecked(true);
    }
    xrayDomainsEdit_->setPlainText(settings.value(QStringLiteral("engine/xrayDomains")).toString());
    return page;
}

QWidget *MainWindow::createGeneralSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(16);
    auto *heading = new QLabel(QStringLiteral("General"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);

    auto *content = new QWidget;
    auto *form = new QVBoxLayout(content);
    form->setContentsMargins(0, 0, 0, 0);
    form->setSpacing(8);
    form->addWidget(new QLabel(QStringLiteral("Python backend URL")));
    apiUrlEdit_ = new QLineEdit;
    apiUrlEdit_->setPlaceholderText(QStringLiteral("http://127.0.0.1:8765"));
    form->addWidget(apiUrlEdit_);
    form->addWidget(makeMutedLabel(QStringLiteral("API текущей версии использует локальный HTTP без токена. Не открывайте backend на внешних сетевых интерфейсах.")));
    layout->addWidget(makeSettingsCard(QStringLiteral("Backend connection"),
                                       QStringLiteral("Адрес локального Python-сервиса, который управляет профилями и движками."),
                                       content));
    layout->addStretch();

    const QSettings settings;
    apiUrlEdit_->setText(settings.value(QStringLiteral("backend/url"),
                                        QStringLiteral("http://127.0.0.1:8765")).toString());
    return page;
}

QWidget *MainWindow::createAppearanceSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("Appearance"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);

    auto *content = new QWidget;
    auto *form = new QFormLayout(content);
    appearanceDensityCombo_ = new QComboBox;
    appearanceDensityCombo_->addItem(QStringLiteral("Comfortable"), QStringLiteral("comfortable"));
    appearanceDensityCombo_->addItem(QStringLiteral("Compact"), QStringLiteral("compact"));
    appearanceFontSizeSpin_ = new QSpinBox;
    appearanceFontSizeSpin_->setRange(9, 13);
    appearanceFontSizeSpin_->setSuffix(QStringLiteral(" pt"));
    form->addRow(QStringLiteral("Плотность списка серверов"), appearanceDensityCombo_);
    form->addRow(QStringLiteral("Размер шрифта"), appearanceFontSizeSpin_);

    QSettings local;
    const QString density = local.value(QStringLiteral("appearance/density"), QStringLiteral("comfortable")).toString();
    const int densityIndex = appearanceDensityCombo_->findData(density);
    appearanceDensityCombo_->setCurrentIndex(densityIndex < 0 ? 0 : densityIndex);
    appearanceFontSizeSpin_->setValue(local.value(QStringLiteral("appearance/fontSize"), 10).toInt());

    layout->addWidget(makeSettingsCard(QStringLiteral("Monochrome interface"),
                                       QStringLiteral("Чёрно-белая цветовая схема остаётся неизменной. Эти параметры управляют только плотностью списка и размером шрифта."),
                                       content));
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createTunSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("TUN"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);

    auto *content = new QWidget;
    auto *form = new QFormLayout(content);
    form->setContentsMargins(0, 0, 0, 0);
    tunCheck_ = new QCheckBox(QStringLiteral("Включить системный TUN"));
    tunInterfaceEdit_ = new QLineEdit;
    tunInterfaceEdit_->setPlaceholderText(QStringLiteral("Автоматически"));
    tunIpv4Edit_ = new QLineEdit;
    tunIpv6Edit_ = new QLineEdit;
    tunMtuSpin_ = new QSpinBox;
    tunMtuSpin_->setRange(576, 9000);
    tunAutoRouteCheck_ = new QCheckBox(QStringLiteral("Автоматически добавить маршруты"));
    tunStrictRouteCheck_ = new QCheckBox(QStringLiteral("Строгая маршрутизация и защита DNS"));
    tunAutoRedirectCheck_ = new QCheckBox(QStringLiteral("Linux: использовать auto_redirect / nftables"));
    form->addRow(tunCheck_);
    form->addRow(QStringLiteral("Имя интерфейса"), tunInterfaceEdit_);
    form->addRow(QStringLiteral("IPv4 address"), tunIpv4Edit_);
    form->addRow(QStringLiteral("IPv6 address"), tunIpv6Edit_);
    form->addRow(QStringLiteral("MTU"), tunMtuSpin_);
    form->addRow(tunAutoRouteCheck_);
    form->addRow(tunStrictRouteCheck_);
    form->addRow(tunAutoRedirectCheck_);
    auto *note = makeMutedLabel(QStringLiteral("TUN создаётся sing-box. В режиме Xray приложение использует sing-box только как TUN-адаптер, а профиль и прокси-соединение обрабатывает Xray. Для системного маршрута могут потребоваться права администратора/root. auto_redirect действует только на Linux."));
    layout->addWidget(makeSettingsCard(QStringLiteral("Virtual network interface"), QStringLiteral("Настройки системного туннеля."), content));
    layout->addWidget(note);
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createDnsSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("DNS"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    auto *content = new QWidget;
    auto *form = new QFormLayout(content);
    dnsEnabledCheck_ = new QCheckBox(QStringLiteral("Использовать заданный DNS"));
    dnsTypeCombo_ = new QComboBox;
    dnsTypeCombo_->addItems({QStringLiteral("tls"), QStringLiteral("https"), QStringLiteral("udp")});
    dnsServerEdit_ = new QLineEdit;
    dnsPortSpin_ = new QSpinBox;
    dnsPortSpin_->setRange(1, 65535);
    connect(dnsTypeCombo_, &QComboBox::currentTextChanged, this, [this](const QString &type) {
        const int currentPort = dnsPortSpin_->value();
        if (type == QStringLiteral("udp") && (currentPort == 443 || currentPort == 853)) {
            dnsPortSpin_->setValue(53);
        } else if (type == QStringLiteral("tls") && (currentPort == 53 || currentPort == 443)) {
            dnsPortSpin_->setValue(853);
        } else if (type == QStringLiteral("https") && (currentPort == 53 || currentPort == 853)) {
            dnsPortSpin_->setValue(443);
        }
    });
    dnsServerNameEdit_ = new QLineEdit;
    dnsStrategyCombo_ = new QComboBox;
    dnsStrategyCombo_->addItems({QStringLiteral("prefer_ipv4"), QStringLiteral("prefer_ipv6"), QStringLiteral("ipv4_only"), QStringLiteral("ipv6_only")});
    dnsDisableCacheCheck_ = new QCheckBox(QStringLiteral("Отключить DNS cache"));
    form->addRow(dnsEnabledCheck_);
    form->addRow(QStringLiteral("Тип DNS"), dnsTypeCombo_);
    form->addRow(QStringLiteral("Сервер"), dnsServerEdit_);
    form->addRow(QStringLiteral("Порт"), dnsPortSpin_);
    form->addRow(QStringLiteral("TLS server name"), dnsServerNameEdit_);
    form->addRow(QStringLiteral("Приоритет IP"), dnsStrategyCombo_);
    form->addRow(dnsDisableCacheCheck_);
    layout->addWidget(makeSettingsCard(QStringLiteral("DNS resolver"), QStringLiteral("sing-box поддерживает UDP, DoT и DoH. Xray поддерживает UDP и DoH; если выбран DoT и Xray работает без TUN, используется системный DNS. В Hybrid и Xray + TUN DNS обрабатывает sing-box. Поле TLS server name применяется к sing-box."), content));
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createRoutingSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("Routing"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    auto *content = new QWidget;
    auto *columns = new QHBoxLayout(content);
    columns->setContentsMargins(0, 0, 0, 0);
    auto *directColumn = new QVBoxLayout;
    directColumn->addWidget(new QLabel(QStringLiteral("Напрямую, по доменам")));
    directDomainsEdit_ = new QPlainTextEdit;
    directDomainsEdit_->setPlaceholderText(QStringLiteral("local.example
internal.example"));
    directColumn->addWidget(directDomainsEdit_);
    auto *blockColumn = new QVBoxLayout;
    blockColumn->addWidget(new QLabel(QStringLiteral("Блокировать, по доменам")));
    blockDomainsEdit_ = new QPlainTextEdit;
    blockDomainsEdit_->setPlaceholderText(QStringLiteral("ads.example
tracker.example"));
    blockColumn->addWidget(blockDomainsEdit_);
    columns->addLayout(directColumn);
    columns->addLayout(blockColumn);
    layout->addWidget(makeSettingsCard(QStringLiteral("Domain rules"), QStringLiteral("Каждый домен с новой строки. Правила применяются к sing-box и Hybrid. В Hybrid правила блокировки и direct проверяются перед передачей домена в Xray."), content), 1);
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createProxySettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("Proxy"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    auto *content = new QWidget;
    auto *form = new QFormLayout(content);
    proxyListenCombo_ = new QComboBox;
    proxyListenCombo_->addItems({QStringLiteral("127.0.0.1"), QStringLiteral("0.0.0.0")});
    mixedPortSpin_ = new QSpinBox;
    mixedPortSpin_->setRange(1, 65535);
    xrayPortSpin_ = new QSpinBox;
    xrayPortSpin_->setRange(1, 65535);
    allowLanCheck_ = new QCheckBox(QStringLiteral("Разрешить подключения из локальной сети"));
    form->addRow(QStringLiteral("Локальный mixed port"), mixedPortSpin_);
    form->addRow(QStringLiteral("Xray SOCKS port"), xrayPortSpin_);
    form->addRow(QStringLiteral("Listen address"), proxyListenCombo_);
    form->addRow(allowLanCheck_);
    layout->addWidget(makeSettingsCard(QStringLiteral("Local proxy"), QStringLiteral("При разрешении LAN порт становится доступен другим устройствам сети. Используйте это только в доверенной локальной сети."), content));
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createSubscriptionsSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("Subscriptions"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    auto *automationContent = new QWidget;
    auto *automationForm = new QFormLayout(automationContent);
    subscriptionUpdateOnStartCheck_ = new QCheckBox(QStringLiteral("Обновлять подписки при запуске backend"));
    subscriptionUpdateIntervalSpin_ = new QSpinBox;
    subscriptionUpdateIntervalSpin_->setRange(0, 10080);
    subscriptionUpdateIntervalSpin_->setSuffix(QStringLiteral(" мин"));
    subscriptionUpdateIntervalSpin_->setSpecialValueText(QStringLiteral("Выключено"));
    automationForm->addRow(subscriptionUpdateOnStartCheck_);
    automationForm->addRow(QStringLiteral("Автообновление по интервалу"), subscriptionUpdateIntervalSpin_);
    layout->addWidget(makeSettingsCard(QStringLiteral("Automatic updates"),
                                       QStringLiteral("Интервал 0 отключает периодическое обновление. Backend проверяет подписки раз в минуту и обновляет те, чей срок подошёл."),
                                       automationContent));
    subscriptionSettingsList_ = new QListWidget;
    layout->addWidget(subscriptionSettingsList_, 1);
    auto *buttons = new QHBoxLayout;
    auto *refresh = new QPushButton(QStringLiteral("Обновить выбранную"));
    auto *remove = new QPushButton(QStringLiteral("Удалить"));
    auto *reload = new QPushButton(QStringLiteral("Перезагрузить список"));
    buttons->addWidget(refresh);
    buttons->addWidget(remove);
    buttons->addStretch();
    buttons->addWidget(reload);
    layout->addLayout(buttons);
    connect(refresh, &QPushButton::clicked, this, &MainWindow::refreshSelectedSubscription);
    connect(remove, &QPushButton::clicked, this, &MainWindow::deleteSelectedSubscription);
    connect(reload, &QPushButton::clicked, this, &MainWindow::refreshSubscriptionList);
    return page;
}

QWidget *MainWindow::createNetworkSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("Network"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    auto *networkContent = new QWidget;
    auto *networkForm = new QFormLayout(networkContent);
    networkAutoDetectCheck_ = new QCheckBox(QStringLiteral("Автоматически определять сетевой интерфейс"));
    networkDefaultInterfaceEdit_ = new QLineEdit;
    networkDefaultInterfaceEdit_->setPlaceholderText(QStringLiteral("Пусто: системный выбор"));
    networkIpv6ModeCombo_ = new QComboBox;
    networkIpv6ModeCombo_->addItems({QStringLiteral("auto"), QStringLiteral("prefer_ipv4"), QStringLiteral("prefer_ipv6"), QStringLiteral("disable")});
    networkForm->addRow(networkAutoDetectCheck_);
    networkForm->addRow(QStringLiteral("Основной интерфейс sing-box"), networkDefaultInterfaceEdit_);
    networkForm->addRow(QStringLiteral("IPv6 mode"), networkIpv6ModeCombo_);
    layout->addWidget(makeSettingsCard(QStringLiteral("Network interface"),
                                       QStringLiteral("Параметры интерфейса применяются к маршрутизации sing-box. Режим IPv6 управляет DNS strategy; он не выключает IPv6 на уровне операционной системы."),
                                       networkContent));
    layout->addWidget(makeSettingsCard(QStringLiteral("Network architecture and safety"), QStringLiteral("sing-box владеет TUN и основным маршрутом. В режиме Xray + TUN sing-box работает как TUN/SOCKS-адаптер. В Hybrid выбранные домены направляются в Xray через локальный SOCKS5. Python API следует оставлять привязанным к 127.0.0.1. Резервные копии содержат секреты доступа."), nullptr));
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createConnectionSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("Connection"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    auto *content = new QWidget;
    auto *form = new QFormLayout(content);
    connectTimeoutSpin_ = new QSpinBox;
    connectTimeoutSpin_->setRange(3, 120);
    startTimeoutSpin_ = new QSpinBox;
    startTimeoutSpin_->setRange(3, 120);
    form->addRow(QStringLiteral("Проверка конфигурации, сек."), connectTimeoutSpin_);
    form->addRow(QStringLiteral("Ожидание локального порта, сек."), startTimeoutSpin_);
    layout->addWidget(makeSettingsCard(QStringLiteral("Connection timeouts"), QStringLiteral("Тайм-аут проверки и запуска движков. Эти значения не меняют задержку самого VPN-сервера."), content));
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createAdvancedSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("Advanced"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    auto *content = new QWidget;
    auto *form = new QFormLayout(content);
    logLevelCombo_ = new QComboBox;
    logLevelCombo_->addItems({QStringLiteral("trace"), QStringLiteral("debug"), QStringLiteral("info"), QStringLiteral("warn"), QStringLiteral("error"), QStringLiteral("fatal"), QStringLiteral("panic")});
    form->addRow(QStringLiteral("Уровень журналирования"), logLevelCombo_);
    layout->addWidget(makeSettingsCard(QStringLiteral("Core diagnostics"), QStringLiteral("Подробные логи могут содержать адреса узлов и технические метаданные. Не публикуйте их без проверки."), content));
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createUpdatesSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("Updates"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    engineInfoLabel_ = makeMutedLabel(QStringLiteral("Проверка исполняемых файлов ещё не завершена."));
    layout->addWidget(makeSettingsCard(QStringLiteral("Installed engines"), QStringLiteral("Hybrid Core проверяет наличие бинарных файлов в PATH или по переменным SING_BOX_BIN и XRAY_BIN. Автоматическая загрузка бинарных файлов не выполняется."), engineInfoLabel_));
    auto *check = new QPushButton(QStringLiteral("Проверить движки"));
    connect(check, &QPushButton::clicked, this, [this]() { api_.fetchEngines(); });
    layout->addWidget(check, 0, Qt::AlignLeft);
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createBackupSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *heading = new QLabel(QStringLiteral("Backup"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    layout->addWidget(makeSettingsCard(QStringLiteral("Backup contains secrets"), QStringLiteral("Резервная копия включает профили, пароли, UUID, ключи и исходные URL подписок. Сохраните файл в защищённом месте."), nullptr));
    auto *exportButton = new QPushButton(QStringLiteral("Экспортировать резервную копию"));
    auto *importButton = new QPushButton(QStringLiteral("Импортировать резервную копию"));
    connect(exportButton, &QPushButton::clicked, this, &MainWindow::exportBackup);
    connect(importButton, &QPushButton::clicked, this, &MainWindow::importBackup);
    layout->addWidget(exportButton, 0, Qt::AlignLeft);
    layout->addWidget(importButton, 0, Qt::AlignLeft);
    layout->addStretch();
    return page;
}

QWidget *MainWindow::createLogsSettingsPage()
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(12);
    auto *header = new QHBoxLayout;
    auto *heading = new QLabel(QStringLiteral("Logs"));
    heading->setObjectName(QStringLiteral("pageTitle"));
    header->addWidget(heading);
    header->addStretch();
    auto *refresh = new QPushButton(QStringLiteral("Обновить"));
    connect(refresh, &QPushButton::clicked, this, [this]() { api_.fetchLogs(); });
    header->addWidget(refresh);
    layout->addLayout(header);
    logs_ = new QPlainTextEdit;
    logs_->setReadOnly(true);
    logs_->setPlaceholderText(QStringLiteral("Журнал backend и сетевых ядер."));
    layout->addWidget(logs_, 1);
    return page;
}

QWidget *MainWindow::createPlaceholderSettingsPage(const QString &title, const QString &description)
{
    auto *page = new QWidget;
    auto *layout = new QVBoxLayout(page);
    layout->setContentsMargins(8, 4, 8, 4);
    layout->setSpacing(16);
    auto *heading = new QLabel(title);
    heading->setObjectName(QStringLiteral("pageTitle"));
    layout->addWidget(heading);
    layout->addWidget(makeSettingsCard(title,
                                       description,
                                       makeMutedLabel(QStringLiteral("Раздел зарезервирован в структуре приложения. Функции будут включаться только после появления соответствующих настроек и API в backend."))));
    layout->addStretch();
    return page;
}

void MainWindow::refreshProfiles()
{
    api_.fetchProfiles();
}

void MainWindow::importSubscription()
{
    const QString url = subscriptionUrl_->text().trimmed();
    if (url.isEmpty()) {
        QMessageBox::information(this, QStringLiteral("Подписка"), QStringLiteral("Введите URL подписки."));
        return;
    }
    importButton_->setEnabled(false);
    api_.importSubscription(url);
    appendLog(QStringLiteral("Начат импорт подписки"));
}

void MainWindow::toggleConnection()
{
    if (busy_) {
        return;
    }
    if (connected_) {
        setBusy(true);
        api_.disconnectEngines();
        return;
    }
    if (selectedProfileId_.isEmpty()) {
        QMessageBox::information(this, QStringLiteral("Подключение"), QStringLiteral("Сначала выберите сервер."));
        return;
    }

    const QString mode = selectedMode();
    const QStringList domains = configuredXrayDomains();
    const bool enableTun = tunCheck_ && tunCheck_->isChecked();

    if (mode == QStringLiteral("hybrid") && domains.isEmpty()) {
        QMessageBox::warning(this, QStringLiteral("Hybrid"),
                             QStringLiteral("Для Hybrid добавьте хотя бы один домен в Settings → Engine Manager."));
        openSettings();
        return;
    }
    setBusy(true);
    api_.connectProfile(selectedProfileId_, mode, domains, enableTun);
    appendLog(QStringLiteral("Запрос подключения: %1").arg(mode));
}

void MainWindow::handleOperation(const QString &operation,
                                 bool success,
                                 const QJsonObject &result,
                                 const QString &errorMessage)
{
    if (operation == QStringLiteral("ping")) {
        if (success && pingStatus_) {
            const bool reachable = result.value(QStringLiteral("reachable")).toBool(false);
            const QJsonValue latency = result.value(QStringLiteral("latency_ms"));
            if (latency.isDouble()) {
                pingStatus_->setText(QStringLiteral("%1 ms%2")
                    .arg(latency.toDouble(), 0, 'f', 1)
                    .arg(reachable ? QString() : QStringLiteral(" · доступность не подтверждена")));
            } else {
                pingStatus_->setText(QStringLiteral("Нет ответа"));
            }
            pingStatus_->setToolTip(result.value(QStringLiteral("method")).toString());
        } else if (pingStatus_) {
            pingStatus_->setText(QStringLiteral("Ошибка проверки"));
            QMessageBox::warning(this, QStringLiteral("Проверка сервера"), errorMessage);
        }
        if (pingButton_) pingButton_->setEnabled(!selectedProfileId_.isEmpty());
        return;
    }
    if (operation == QStringLiteral("settings_load")) {
        if (success) applySettingsToWidgets(result.value(QStringLiteral("settings")).toObject());
        else appendLog(QStringLiteral("Не удалось загрузить настройки: %1").arg(errorMessage));
        return;
    }
    if (operation == QStringLiteral("settings_save")) {
        if (success) {
            applySettingsToWidgets(result.value(QStringLiteral("settings")).toObject());
            appendLog(QStringLiteral("Настройки сохранены"));
            QMessageBox::information(this, QStringLiteral("Настройки"), QStringLiteral("Настройки сохранены."));
        } else {
            QMessageBox::warning(this, QStringLiteral("Настройки"), errorMessage);
        }
        return;
    }
    if (operation == QStringLiteral("subscriptions")) {
        if (success && subscriptionSettingsList_) {
            subscriptionSettingsList_->clear();
            const QJsonArray items = result.value(QStringLiteral("subscriptions")).toArray();
            for (const QJsonValue &value : items) {
                const QJsonObject item = value.toObject();
                auto *entry = new QListWidgetItem(QStringLiteral("%1  ·  %2 серверов")
                    .arg(item.value(QStringLiteral("name")).toString())
                    .arg(item.value(QStringLiteral("profile_count")).toInt()));
                entry->setData(Qt::UserRole, item.value(QStringLiteral("id")).toString());
                entry->setToolTip(item.value(QStringLiteral("updated_at")).toString());
                subscriptionSettingsList_->addItem(entry);
            }
        }
        return;
    }
    if (operation == QStringLiteral("subscription_refresh")) {
        if (success) {
            refreshProfiles();
            refreshSubscriptionList();
            appendLog(QStringLiteral("Подписка обновлена"));
        } else QMessageBox::warning(this, QStringLiteral("Подписка"), errorMessage);
        return;
    }
    if (operation == QStringLiteral("subscription_delete")) {
        if (success) {
            refreshProfiles();
            refreshSubscriptionList();
            appendLog(QStringLiteral("Подписка удалена"));
        } else QMessageBox::warning(this, QStringLiteral("Подписка"), errorMessage);
        return;
    }
    if (operation == QStringLiteral("logs_load")) {
        if (success && logs_) {
            logs_->clear();
            const QJsonObject engines = result.value(QStringLiteral("engines")).toObject();
            const QJsonArray events = result.value(QStringLiteral("events")).toArray();
            for (const QJsonValue &line : events) logs_->appendPlainText(line.toString());
            for (auto it = engines.constBegin(); it != engines.constEnd(); ++it) {
                logs_->appendPlainText(QStringLiteral("\n[%1]").arg(it.key()));
                for (const QJsonValue &line : it.value().toArray()) logs_->appendPlainText(line.toString());
            }
        }
        return;
    }
    if (operation == QStringLiteral("engines_load")) {
        if (success && engineInfoLabel_) {
            QStringList lines;
            for (const QString &name : {QStringLiteral("sing-box"), QStringLiteral("xray")}) {
                const QJsonObject item = result.value(name).toObject();
                lines.append(QStringLiteral("%1: %2\n%3")
                    .arg(name, item.value(QStringLiteral("available")).toBool() ? QStringLiteral("доступен") : QStringLiteral("не найден"),
                         item.value(QStringLiteral("resolved_path")).toString(item.value(QStringLiteral("configured_path")).toString())));
            }
            engineInfoLabel_->setText(lines.join(QStringLiteral("\n\n")));
        }
        return;
    }
    if (operation == QStringLiteral("backup_export")) {
        if (!success) {
            QMessageBox::warning(this, QStringLiteral("Резервная копия"), errorMessage);
            return;
        }
        const QString path = QFileDialog::getSaveFileName(this, QStringLiteral("Сохранить резервную копию"),
                                                           QStringLiteral("hybrid-core-backup.json"), QStringLiteral("JSON backup (*.json)"));
        if (path.isEmpty()) return;
        QFile file(path);
        if (!file.open(QIODevice::WriteOnly)) {
            QMessageBox::warning(this, QStringLiteral("Резервная копия"), file.errorString());
            return;
        }
        file.write(QJsonDocument(result).toJson(QJsonDocument::Indented));
        QMessageBox::information(this, QStringLiteral("Резервная копия"), QStringLiteral("Файл сохранён."));
        return;
    }
    if (operation == QStringLiteral("backup_import")) {
        if (success) {
            refreshProfiles();
            refreshSubscriptionList();
            api_.fetchSettings();
            QMessageBox::information(this, QStringLiteral("Резервная копия"), QStringLiteral("Данные импортированы."));
        } else QMessageBox::warning(this, QStringLiteral("Резервная копия"), errorMessage);
        return;
    }
    if (operation == QStringLiteral("import")) {
        importButton_->setEnabled(true);
        if (success) {
            const int count = result.value(QStringLiteral("count")).toInt();
            subscriptionUrl_->clear();
            appendLog(QStringLiteral("Импорт завершён: %1 профилей").arg(count));
            refreshProfiles();
            refreshSubscriptionList();
            QMessageBox::information(this, QStringLiteral("Подписка импортирована"),
                                     QStringLiteral("Загружено профилей: %1").arg(count));
        } else {
            appendLog(QStringLiteral("Ошибка импорта: %1").arg(errorMessage));
            QMessageBox::warning(this, QStringLiteral("Ошибка импорта"), errorMessage);
        }
        return;
    }

    if (operation == QStringLiteral("connect")) {
        setBusy(false);
        if (success) {
            appendLog(QStringLiteral("Движки запущены: %1").arg(result.value(QStringLiteral("running")).toArray().size()));
            refreshStatus();
        } else {
            appendLog(QStringLiteral("Ошибка подключения: %1").arg(errorMessage));
            QMessageBox::critical(this, QStringLiteral("Не удалось подключиться"), errorMessage);
        }
        return;
    }

    if (operation == QStringLiteral("disconnect")) {
        setBusy(false);
        if (success) {
            setConnected(false, QStringLiteral("Соединение завершено"));
            appendLog(QStringLiteral("Соединение отключено"));
        } else {
            QMessageBox::warning(this, QStringLiteral("Ошибка отключения"), errorMessage);
        }
        refreshStatus();
        return;
    }

    if (!success && operation != QStringLiteral("status")) {
        appendLog(QStringLiteral("%1: %2").arg(operation, errorMessage));
    }
}

void MainWindow::handleStatus(const QJsonObject &status)
{
    const bool isConnected = status.value(QStringLiteral("connected")).toBool(false);
    setConnected(isConnected);
    if (isConnected) {
        const int seconds = status.value(QStringLiteral("uptime_seconds")).toInt();
        const int hours = seconds / 3600;
        const int minutes = (seconds % 3600) / 60;
        const int remainder = seconds % 60;
        connectionStatus_->setText(QStringLiteral("Подключено · %1:%2:%3")
            .arg(hours, 2, 10, QLatin1Char('0'))
            .arg(minutes, 2, 10, QLatin1Char('0'))
            .arg(remainder, 2, 10, QLatin1Char('0')));
    }

    const QJsonObject engines = status.value(QStringLiteral("engines")).toObject();
    QStringList running;
    for (auto it = engines.constBegin(); it != engines.constEnd(); ++it) {
        if (it.value().toObject().value(QStringLiteral("running")).toBool()) {
            running.append(it.key());
        }
    }
    if (isConnected && !running.isEmpty()) {
        connectionStatus_->setToolTip(QStringLiteral("Активные движки: %1").arg(running.join(QStringLiteral(", "))));
    }
}

void MainWindow::updateSelectedProfile(const QModelIndex &current)
{
    const QModelIndex sourceIndex = serverFilter_ ? serverFilter_->mapToSource(current) : current;
    const QJsonObject profile = serverModel_.profileAt(sourceIndex.row());
    selectedProfileId_ = profile.value(QStringLiteral("id")).toString();
    const QString name = profile.value(QStringLiteral("name")).toString();
    const QString server = profile.value(QStringLiteral("server")).toString();
    const int port = profile.value(QStringLiteral("port")).toInt();
    const QString protocol = profile.value(QStringLiteral("protocol")).toString().toUpper();

    if (selectedProfileId_.isEmpty()) {
        selectedName_->setText(QStringLiteral("Сервер не выбран"));
        selectedAddress_->setText(QStringLiteral("Выберите сервер в списке слева"));
        connectButton_->setEnabled(false);
        if (pingButton_) pingButton_->setEnabled(false);
        if (pingStatus_) pingStatus_->setText(QStringLiteral("Задержка не проверена"));
        return;
    }

    selectedName_->setText(name.isEmpty() ? server : name);
    selectedAddress_->setText(QStringLiteral("%1:%2  ·  %3").arg(server).arg(port).arg(protocol));
    connectButton_->setEnabled(!busy_ && !connected_);
    if (pingButton_) pingButton_->setEnabled(true);
    if (pingStatus_) pingStatus_->setText(QStringLiteral("Задержка не проверена"));
}

void MainWindow::pingSelectedProfile()
{
    if (selectedProfileId_.isEmpty() || !pingButton_) return;
    pingButton_->setEnabled(false);
    pingStatus_->setText(QStringLiteral("Проверка..."));
    api_.pingProfile(selectedProfileId_);
}

void MainWindow::saveSettings()
{
    const QUrl backendUrl(apiUrlEdit_->text().trimmed());
    const QString backendHost = backendUrl.host().toLower();
    const bool loopbackHost = backendHost == QStringLiteral("localhost") ||
                              backendHost == QStringLiteral("127.0.0.1") ||
                              backendHost == QStringLiteral("::1");
    if (!backendUrl.isValid() || !loopbackHost ||
        (backendUrl.scheme() != QStringLiteral("http") && backendUrl.scheme() != QStringLiteral("https"))) {
        QMessageBox::warning(this, QStringLiteral("Настройки"), QStringLiteral("Backend без аутентификации разрешено подключать только по loopback: localhost, 127.0.0.1 или ::1."));
        return;
    }
    QSettings localSettings;
    localSettings.setValue(QStringLiteral("backend/url"), backendUrl.toString(QUrl::FullyEncoded));
    if (appearanceDensityCombo_) {
        localSettings.setValue(QStringLiteral("appearance/density"), appearanceDensityCombo_->currentData().toString());
        localSettings.setValue(QStringLiteral("appearance/fontSize"), appearanceFontSizeSpin_->value());
        QFont appFont = QApplication::font();
        appFont.setPointSize(appearanceFontSizeSpin_->value());
        QApplication::setFont(appFont);
        serverList_->setSpacing(appearanceDensityCombo_->currentData().toString() == QStringLiteral("compact") ? 1 : 3);
    }
    api_.setBaseUrl(backendUrl);
    api_.updateSettings(collectSettingsFromWidgets());
    appendLog(QStringLiteral("Отправлено сохранение настроек"));
}

void MainWindow::applySettingsToWidgets(const QJsonObject &settings)
{
    loadedSettings_ = settings;
    const QJsonObject engine = settings.value(QStringLiteral("engine")).toObject();
    const QString mode = engine.value(QStringLiteral("mode")).toString(QStringLiteral("sing-box"));
    singBoxRadio_->setChecked(mode == QStringLiteral("sing-box"));
    xrayRadio_->setChecked(mode == QStringLiteral("xray"));
    hybridRadio_->setChecked(mode == QStringLiteral("hybrid"));
    singBoxPathEdit_->setText(engine.value(QStringLiteral("sing_box_path")).toString());
    xrayPathEdit_->setText(engine.value(QStringLiteral("xray_path")).toString());
    xrayDomainsEdit_->setPlainText(engine.value(QStringLiteral("xray_domains")).toArray().isEmpty()
                                       ? QString() : [&engine]() {
                                             QStringList values;
                                             for (const auto &value : engine.value(QStringLiteral("xray_domains")).toArray()) values.append(value.toString());
                                             return values.join(QLatin1Char('\n'));
                                         }());

    const QJsonObject tun = settings.value(QStringLiteral("tun")).toObject();
    tunCheck_->setChecked(tun.value(QStringLiteral("enabled")).toBool());
    tunInterfaceEdit_->setText(tun.value(QStringLiteral("interface_name")).toString());
    tunIpv4Edit_->setText(tun.value(QStringLiteral("ipv4_address")).toString(QStringLiteral("172.19.0.1/30")));
    tunIpv6Edit_->setText(tun.value(QStringLiteral("ipv6_address")).toString(QStringLiteral("fdfe:dcba:9876::1/126")));
    tunMtuSpin_->setValue(tun.value(QStringLiteral("mtu")).toInt(9000));
    tunAutoRouteCheck_->setChecked(tun.value(QStringLiteral("auto_route")).toBool(true));
    tunStrictRouteCheck_->setChecked(tun.value(QStringLiteral("strict_route")).toBool(true));
    tunAutoRedirectCheck_->setChecked(tun.value(QStringLiteral("auto_redirect")).toBool(false));

    const QJsonObject dns = settings.value(QStringLiteral("dns")).toObject();
    dnsEnabledCheck_->setChecked(dns.value(QStringLiteral("enabled")).toBool(true));
    dnsTypeCombo_->setCurrentText(dns.value(QStringLiteral("type")).toString(QStringLiteral("tls")));
    dnsServerEdit_->setText(dns.value(QStringLiteral("server")).toString(QStringLiteral("1.1.1.1")));
    dnsPortSpin_->setValue(dns.value(QStringLiteral("port")).toInt(853));
    dnsServerNameEdit_->setText(dns.value(QStringLiteral("server_name")).toString(QStringLiteral("cloudflare-dns.com")));
    dnsStrategyCombo_->setCurrentText(dns.value(QStringLiteral("strategy")).toString(QStringLiteral("prefer_ipv4")));
    dnsDisableCacheCheck_->setChecked(dns.value(QStringLiteral("disable_cache")).toBool(false));

    const QJsonObject routing = settings.value(QStringLiteral("routing")).toObject();
    auto arrayToText = [](const QJsonArray &array) {
        QStringList values;
        for (const auto &value : array) values.append(value.toString());
        return values.join(QLatin1Char('\n'));
    };
    directDomainsEdit_->setPlainText(arrayToText(routing.value(QStringLiteral("direct_domains")).toArray()));
    blockDomainsEdit_->setPlainText(arrayToText(routing.value(QStringLiteral("block_domains")).toArray()));

    const QJsonObject subscriptions = settings.value(QStringLiteral("subscriptions")).toObject();
    subscriptionUpdateOnStartCheck_->setChecked(subscriptions.value(QStringLiteral("update_on_start")).toBool(false));
    subscriptionUpdateIntervalSpin_->setValue(subscriptions.value(QStringLiteral("auto_update_minutes")).toInt(0));

    const QJsonObject network = settings.value(QStringLiteral("network")).toObject();
    networkAutoDetectCheck_->setChecked(network.value(QStringLiteral("auto_detect_interface")).toBool(true));
    networkDefaultInterfaceEdit_->setText(network.value(QStringLiteral("default_interface")).toString());
    networkIpv6ModeCombo_->setCurrentText(network.value(QStringLiteral("ipv6_mode")).toString(QStringLiteral("auto")));

    const QJsonObject proxy = settings.value(QStringLiteral("proxy")).toObject();
    proxyListenCombo_->setCurrentText(proxy.value(QStringLiteral("listen")).toString(QStringLiteral("127.0.0.1")));
    mixedPortSpin_->setValue(proxy.value(QStringLiteral("mixed_port")).toInt(2080));
    xrayPortSpin_->setValue(proxy.value(QStringLiteral("xray_socks_port")).toInt(2081));
    allowLanCheck_->setChecked(proxy.value(QStringLiteral("allow_lan")).toBool(false));

    const QJsonObject advanced = settings.value(QStringLiteral("advanced")).toObject();
    logLevelCombo_->setCurrentText(advanced.value(QStringLiteral("log_level")).toString(QStringLiteral("info")));
    connectTimeoutSpin_->setValue(advanced.value(QStringLiteral("connect_timeout_seconds")).toInt(20));
    startTimeoutSpin_->setValue(advanced.value(QStringLiteral("process_start_timeout_seconds")).toInt(8));
}

QJsonObject MainWindow::collectSettingsFromWidgets() const
{
    QJsonObject settings = loadedSettings_;
    auto splitLines = [](const QString &text) {
        QJsonArray result;
        const QStringList lines = text.split(QRegularExpression(QStringLiteral("[\\s,;]+")), Qt::SkipEmptyParts);
        for (const QString &line : lines) result.append(line.trimmed().toLower());
        return result;
    };

    QJsonObject engine = settings.value(QStringLiteral("engine")).toObject();
    engine.insert(QStringLiteral("mode"), selectedMode());
    engine.insert(QStringLiteral("hybrid_distribution"), QStringLiteral("domain"));
    engine.insert(QStringLiteral("xray_domains"), splitLines(xrayDomainsEdit_->toPlainText()));
    engine.insert(QStringLiteral("sing_box_path"), singBoxPathEdit_->text().trimmed());
    engine.insert(QStringLiteral("xray_path"), xrayPathEdit_->text().trimmed());
    settings.insert(QStringLiteral("engine"), engine);

    QJsonObject tun = settings.value(QStringLiteral("tun")).toObject();
    tun.insert(QStringLiteral("enabled"), tunCheck_->isChecked());
    tun.insert(QStringLiteral("interface_name"), tunInterfaceEdit_->text().trimmed());
    tun.insert(QStringLiteral("ipv4_address"), tunIpv4Edit_->text().trimmed());
    tun.insert(QStringLiteral("ipv6_address"), tunIpv6Edit_->text().trimmed());
    tun.insert(QStringLiteral("mtu"), tunMtuSpin_->value());
    tun.insert(QStringLiteral("auto_route"), tunAutoRouteCheck_->isChecked());
    tun.insert(QStringLiteral("strict_route"), tunStrictRouteCheck_->isChecked());
    tun.insert(QStringLiteral("auto_redirect"), tunAutoRedirectCheck_->isChecked());
    settings.insert(QStringLiteral("tun"), tun);

    QJsonObject dns = settings.value(QStringLiteral("dns")).toObject();
    dns.insert(QStringLiteral("enabled"), dnsEnabledCheck_->isChecked());
    dns.insert(QStringLiteral("type"), dnsTypeCombo_->currentText());
    dns.insert(QStringLiteral("server"), dnsServerEdit_->text().trimmed());
    dns.insert(QStringLiteral("port"), dnsPortSpin_->value());
    dns.insert(QStringLiteral("server_name"), dnsServerNameEdit_->text().trimmed());
    dns.insert(QStringLiteral("strategy"), dnsStrategyCombo_->currentText());
    dns.insert(QStringLiteral("disable_cache"), dnsDisableCacheCheck_->isChecked());
    settings.insert(QStringLiteral("dns"), dns);

    QJsonObject routing = settings.value(QStringLiteral("routing")).toObject();
    routing.insert(QStringLiteral("direct_domains"), splitLines(directDomainsEdit_->toPlainText()));
    routing.insert(QStringLiteral("block_domains"), splitLines(blockDomainsEdit_->toPlainText()));
    settings.insert(QStringLiteral("routing"), routing);

    QJsonObject proxy = settings.value(QStringLiteral("proxy")).toObject();
    proxy.insert(QStringLiteral("listen"), proxyListenCombo_->currentText());
    proxy.insert(QStringLiteral("mixed_port"), mixedPortSpin_->value());
    proxy.insert(QStringLiteral("xray_socks_port"), xrayPortSpin_->value());
    proxy.insert(QStringLiteral("allow_lan"), allowLanCheck_->isChecked());
    settings.insert(QStringLiteral("proxy"), proxy);

    QJsonObject subscriptions = settings.value(QStringLiteral("subscriptions")).toObject();
    subscriptions.insert(QStringLiteral("update_on_start"), subscriptionUpdateOnStartCheck_->isChecked());
    subscriptions.insert(QStringLiteral("auto_update_minutes"), subscriptionUpdateIntervalSpin_->value());
    settings.insert(QStringLiteral("subscriptions"), subscriptions);

    QJsonObject network = settings.value(QStringLiteral("network")).toObject();
    network.insert(QStringLiteral("auto_detect_interface"), networkAutoDetectCheck_->isChecked());
    network.insert(QStringLiteral("default_interface"), networkDefaultInterfaceEdit_->text().trimmed());
    network.insert(QStringLiteral("ipv6_mode"), networkIpv6ModeCombo_->currentText());
    settings.insert(QStringLiteral("network"), network);

    QJsonObject advanced = settings.value(QStringLiteral("advanced")).toObject();
    advanced.insert(QStringLiteral("log_level"), logLevelCombo_->currentText());
    advanced.insert(QStringLiteral("connect_timeout_seconds"), connectTimeoutSpin_->value());
    advanced.insert(QStringLiteral("process_start_timeout_seconds"), startTimeoutSpin_->value());
    settings.insert(QStringLiteral("advanced"), advanced);
    return settings;
}

void MainWindow::refreshSubscriptionList()
{
    api_.fetchSubscriptions();
}

void MainWindow::refreshSelectedSubscription()
{
    if (!subscriptionSettingsList_ || !subscriptionSettingsList_->currentItem()) return;
    api_.refreshSubscription(subscriptionSettingsList_->currentItem()->data(Qt::UserRole).toString());
}

void MainWindow::deleteSelectedSubscription()
{
    if (!subscriptionSettingsList_ || !subscriptionSettingsList_->currentItem()) return;
    const auto answer = QMessageBox::question(this, QStringLiteral("Удалить подписку"),
                                               QStringLiteral("Удалить подписку и связанные с ней профили?"));
    if (answer == QMessageBox::Yes) {
        api_.deleteSubscription(subscriptionSettingsList_->currentItem()->data(Qt::UserRole).toString());
    }
}

void MainWindow::exportBackup()
{
    const auto answer = QMessageBox::warning(this, QStringLiteral("Резервная копия"),
        QStringLiteral("Файл будет содержать пароли, UUID, ключи и URL подписок. Храните его как пароль. Продолжить?"),
        QMessageBox::Yes | QMessageBox::Cancel, QMessageBox::Cancel);
    if (answer == QMessageBox::Yes) api_.exportBackup();
}

void MainWindow::importBackup()
{
    const QString path = QFileDialog::getOpenFileName(this, QStringLiteral("Импорт резервной копии"), {}, QStringLiteral("JSON backup (*.json)"));
    if (path.isEmpty()) return;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        QMessageBox::warning(this, QStringLiteral("Резервная копия"), file.errorString());
        return;
    }
    QJsonParseError parseError;
    const QJsonDocument document = QJsonDocument::fromJson(file.readAll(), &parseError);
    if (parseError.error != QJsonParseError::NoError || !document.isObject()) {
        QMessageBox::warning(this, QStringLiteral("Резервная копия"), QStringLiteral("Файл не является корректным JSON."));
        return;
    }
    const auto answer = QMessageBox::question(this, QStringLiteral("Импорт резервной копии"),
                                               QStringLiteral("Импортировать профили и настройки из этого файла?"));
    if (answer == QMessageBox::Yes) api_.importBackup(document.object());
}

void MainWindow::openSettings()
{
    pages_->setCurrentWidget(settingsPage_);
}

void MainWindow::openDashboard()
{
    pages_->setCurrentWidget(dashboardPage_);
}

void MainWindow::setBusy(bool busy)
{
    busy_ = busy;
    connectButton_->setEnabled(!busy && (!selectedProfileId_.isEmpty() || connected_));
    importButton_->setEnabled(!busy);
    connectButton_->setText(busy ? QStringLiteral("WAIT") : (connected_ ? QStringLiteral("DISCONNECT") : QStringLiteral("CONNECT")));
}

void MainWindow::setConnected(bool connected, const QString &message)
{
    connected_ = connected;
    connectionStatus_->setText(message.isEmpty()
                                  ? (connected ? QStringLiteral("Подключено") : QStringLiteral("Не подключено"))
                                  : message);
    connectButton_->setText(connected ? QStringLiteral("DISCONNECT") : QStringLiteral("CONNECT"));
    connectButton_->setEnabled(!busy_ && (!selectedProfileId_.isEmpty() || connected));
    if (connected) {
        connectButton_->setStyleSheet(QStringLiteral("background: #d9d9d9; color: #080808;"));
    } else {
        connectButton_->setStyleSheet(QString());
    }
}

void MainWindow::appendLog(const QString &message)
{
    if (!logs_) {
        logs_ = new QPlainTextEdit;
        logs_->setReadOnly(true);
    }
    logs_->appendPlainText(message);
}

QString MainWindow::selectedMode() const
{
    if (xrayRadio_ && xrayRadio_->isChecked()) {
        return QStringLiteral("xray");
    }
    if (hybridRadio_ && hybridRadio_->isChecked()) {
        return QStringLiteral("hybrid");
    }
    return QStringLiteral("sing-box");
}

QStringList MainWindow::configuredXrayDomains() const
{
    QStringList domains;
    if (!xrayDomainsEdit_) {
        return domains;
    }
    const QStringList lines = xrayDomainsEdit_->toPlainText().split(QRegularExpression(QStringLiteral("[\\s,;]+")), Qt::SkipEmptyParts);
    for (const QString &line : lines) {
        const QString domain = line.trimmed().toLower();
        if (!domain.isEmpty() && !domains.contains(domain)) {
            domains.append(domain);
        }
    }
    return domains;
}

void MainWindow::refreshStatus()
{
    api_.fetchStatus();
}
