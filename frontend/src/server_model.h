#pragma once

#include <QAbstractListModel>
#include <QJsonArray>
#include <QJsonObject>

class ServerModel final : public QAbstractListModel
{
    Q_OBJECT

public:
    enum Roles {
        ProfileIdRole = Qt::UserRole + 1,
        NameRole,
        ServerRole,
        PortRole,
        ProtocolRole,
        SecurityRole
    };

    explicit ServerModel(QObject *parent = nullptr);
    int rowCount(const QModelIndex &parent = QModelIndex()) const override;
    QVariant data(const QModelIndex &index, int role = Qt::DisplayRole) const override;
    QHash<int, QByteArray> roleNames() const override;
    void setProfiles(const QJsonArray &profiles);
    QJsonObject profileAt(int row) const;

private:
    QList<QJsonObject> profiles_;
};
