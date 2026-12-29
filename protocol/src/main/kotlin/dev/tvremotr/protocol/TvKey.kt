package dev.tvremotr.protocol

/** Android key codes the remote can send. Codes match `android.view.KeyEvent`. */
enum class TvKey(val code: Int) {
    Home(3), Back(4),
    Num0(7), Num1(8), Num2(9), Num3(10), Num4(11), Num5(12), Num6(13), Num7(14), Num8(15), Num9(16),
    Up(19), Down(20), Left(21), Right(22), Center(23),
    VolumeUp(24), VolumeDown(25), Mute(164),
    Power(26), Sleep(223), Wake(224),
    Enter(66), Delete(67),
    Menu(82), Search(84), Info(165), Settings(176), Guide(172), Dvr(173), Captions(175),
    PlayPause(85), Stop(86), Next(87), Previous(88), Rewind(89), FastForward(90), Record(130),
    ChannelUp(166), ChannelDown(167), LastChannel(229),
    Tv(170), Input(178), Hdmi1(243), Hdmi2(244), Hdmi3(245), Hdmi4(246),
    Red(183), Green(184), Yellow(185), Blue(186),
    AppSwitch(187), AllApps(284), AudioTrack(222), Zoom(255), Teletext(233), Help(259),

    A(29), B(30), C(31), D(32), E(33), F(34), G(35), H(36), I(37), J(38), K(39), L(40), M(41),
    N(42), O(43), P(44), Q(45), R(46), S(47), T(48), U(49), V(50), W(51), X(52), Y(53), Z(54),
    Comma(55), Period(56), Space(62), Grave(68), Minus(69), Equals(70), LeftBracket(71),
    RightBracket(72), Backslash(73), Semicolon(74), Apostrophe(75), Slash(76), At(77), Pound(18),
    Star(17), Plus(81);

    companion object {
        private val byCode = entries.associateBy { it.code }
        private val symbols = mapOf(
            ' ' to Space, ',' to Comma, '.' to Period, '`' to Grave, '-' to Minus, '=' to Equals,
            '[' to LeftBracket, ']' to RightBracket, '\\' to Backslash, ';' to Semicolon,
            '\'' to Apostrophe, '/' to Slash, '@' to At, '#' to Pound, '*' to Star, '+' to Plus,
        )

        fun fromCode(code: Int): TvKey? = byCode[code]

        fun digit(n: Int): TvKey = byCode.getValue(Num0.code + n)

        /**
         * The key that types [char], or null when no single key does. There is no way to send a
         * shift state, so capitals come out as lowercase.
         */
        fun forChar(char: Char): TvKey? = when (char) {
            in '0'..'9' -> digit(char - '0')
            in 'a'..'z' -> byCode[A.code + (char - 'a')]
            in 'A'..'Z' -> byCode[A.code + (char - 'A')]
            else -> symbols[char]
        }
    }
}
