import UIKit

extension UIListContentConfiguration {
    // UIKit 的列表预设会单独响应动态字体，包括把左右排列的标题和值改成上下排列。
    mutating func useAppFonts(primary: UIFont, secondary: UIFont? = nil) {
        textProperties.font = primary
        textProperties.adjustsFontForContentSizeCategory = false
        if let secondary = secondary {
            secondaryTextProperties.font = secondary
            secondaryTextProperties.adjustsFontForContentSizeCategory = false
        }
    }

    static func appValueCell(title: String, value: String?, enabled: Bool = true) -> Self {
        var content = Self.valueCell()
        let font = UIFont.systemFont(ofSize: 17)
        content.useAppFonts(primary: font, secondary: font)
        content.prefersSideBySideTextAndSecondaryText = true
        content.text = title
        content.secondaryText = value
        content.textProperties.color = enabled ? .defFontPrimaryColor : .systemGray3
        content.secondaryTextProperties.color = enabled ? .defFontSecondColor : .systemGray3
        return content
    }
}

extension UITableViewHeaderFooterView {
    static func appSection(_ text: String, footer: Bool = false) -> UITableViewHeaderFooterView {
        let view = UITableViewHeaderFooterView(reuseIdentifier: nil)
        var content = footer ? UIListContentConfiguration.groupedFooter() : .groupedHeader()
        content.text = text
        content.useAppFonts(primary: footer ? .systemFont(ofSize: 13) : .systemFont(ofSize: 16, weight: .medium))
        content.textProperties.numberOfLines = 0
        view.contentConfiguration = content
        return view
    }
}
