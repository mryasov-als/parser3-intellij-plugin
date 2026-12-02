# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3683[field_3692;field_3690][locals]
$field_3693[
	$.field_3694(0)
	$.field_3695(2)
	$.field_3696(0)
	$.field_3697(0)
	$.field_3698[<br />]
	$.field_3699[<p>]
	$.field_3700[</p>]
	$.field_3701(0)
	$.field_3702(0)
	$.field_1969(0)
	$.field_3703(0)
	$.field_3704(0)
	$.field_3705(1)
	$.field_3706(2)
	$.field_3707(2)
	$.field_3708(0)
	$.field_1727(0)
	$.field_3709(0)
	$.field_3710[field_3695,field_3705,field_3706]
]

^if(!$MAIN:field_3711){
	$MAIN:field_3711(true)
	^use[field_718/field_1543.p]
	^use[field_718/field_1726.p]
	^use[field_718/field_719.p]
	^use[field_718/field_1170.p]
}
^if(!^field_3692.match[<[field_746]+[^^>]*>][i]){
	^if(^field_3693.field_3701.int(0)){
		$field_3692[^field_3692.match[\n{3,}][g]{^#0A^#0A}]
		$field_3692[^field_3692.match[\TestType_590][]{$field_3693.field_3699}]
		$field_3692[^field_3692.match[\s*?\z][]{$field_3693.field_3700}]
		$field_3692[^field_3692.match[\n{2}][g]{${field_3693.field_3700}$field_3693.field_3699}]
	}
	^if(^field_3693.field_3704.int(0)){
		$field_3692[^field_3692.match[\n][g]{$field_3693.field_3698}]
	}
	$field_3692[^field_3692.match[($field_3693.field_3698|${field_3693.field_3700}(?!\z))][g]{${match.1}^#0A}]
}
$field_3692[^field_1726:process[$field_3692][
		$.field_1727(^field_3693.field_1727.int(0))
		$.field_1572(^field_3693.field_3695.int(2))
		$.field_1573(^field_3693.field_3695.int(2))
		$.field_1575(^field_3693.field_3695.int(2))
		$.field_1578(^field_3693.field_3696.int(0) == 1)
		$.field_1563[^switch(^field_3693.field_3705.int(1)){
			^case(2){field_811 field_823}
			^case(3){field_823 field_834}
			^case(4){field_810 field_810}
			^case(5){field_825 field_837}
			^case(6){field_839 field_825}
			^case(DEFAULT){field_822 field_833}
		}]
		$.field_1566[^switch(^field_3693.field_3706.int(2)){
			^case(1){field_822 field_833}
			^case(3){field_823 field_834}
			^case(4){field_810 field_810}
			^case(5){field_825 field_837}
			^case(6){field_839 field_825}
			^case[DEFAULT]{field_811 field_823}
		}]
	]
]
$field_3692[^field_3692.trim[]]

^if(def $field_3692 && !def $MAIN:field_3712){
	^if(^field_3693.field_3694.int(0)){
		$field_3692[^field_3692.match[(?!\d)(?:&field_750^;|\s+)%(&field_750^;|\s+|[,.])?][g]{%$match.1}]
		$field_3692[^field_3692.match[(?:&field_750^;|\s+)[\.:](&field_750^;|\s+)][g]{.$match.1}]
		$field_3692[^field_3692.match[(?:&field_750^;|\s+)(&([field_3713][as]|[field_3714][d])field_3715^;|&field_810^;|&field_839^;),][g]{${match.1},}]
		$field_3692[^field_3692.match[,([:!?\^)\^]\^}])][g]{.$match.1}]
	}

	$field_3716[$field_3692]
	^if(^field_3693.field_1969.int(0)){
		$field_3692[^field_3692.match[(?<=^^|[^^\^^])([\^$\^;\^@\^[\^]\^{\^}]|\^^(?=^$|[^^\^^\^$\^;\^@\^[\^]\^{\^}]))][g]{^^$match.1}]
	}
}
$field_3717(^field_3693.field_1969.int(0) && ^field_3693.field_3695.int(0))

^if(!$field_3717){
	^if(^field_3693.field_1969.int(0)){$field_3692[^field_3692.match[&][field_119]{&field_747^;}]}
}

^if(^field_3693.field_3695.int(0)){
	$field_3718[$field_3716]
	$field_3718[^field_3718.match[(<field_796>.+?</field_796>)][g]{<span class="field_796">$match.1</span>}]
	$field_3718[^field_3718.match[(\&.+?^;)][field_119]{<span class="field_342">$match.1</span>}]
}

$field_3692[^field_3692.replace[&field_749^;);&field_827^;)]]
$result[$field_3692]

^if(def $field_3690){
	$result[^result.match[\n][g]{<br />}]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2433[text;field_111][locals]
$text[^taint[as-is][$text]]
^if(!def $field_111){
	$text[^text.match[\n][g]{<br />^#0A}]
}
$text[^text.match[</li><br />][field_119]{</li>}]
$text[^text.match[</ol><br />][field_119]{</ol>}]
$text[^text.match[<ol><br />][field_119]{<ol>}]
$result[$text]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2613[field_3724;field_3725;field_3726;field_3727][field_3728;field_3729;field_3730;field_3731;field_3732;field_3733;field_3734;field_3735;field_3736;field_3737]
$field_3724(^math:round($field_3724))
$field_3724[$field_3724]
$field_3729(^math:sign($field_3724))
$field_3730[^field_3724.split[.][field_1695]]
$field_3731[^eval(^math:abs($field_3730.0))[%.field_3081]]
$field_3732[$field_3730.1]
$field_3734(^field_3732.length[])
$field_3727(^field_3727.int($field_3734))
^if(!def $field_3725){
	$field_3725[&field_750^;]
}

^if(^field_3731.length[] > 4){
	$field_3738(^field_3731.length[] % 3)
	^if($field_3738){
		$field_3735[^field_3731.match[^^(\d{$field_3738})(\d*)]]
		$field_3733[$field_3735.1]
		$field_3731[$field_3735.2]
		$field_3728(1)
	}{
		$field_3733[]
		$field_3728(0)
	}
	$field_3733[$field_3733^field_3731.match[(\d{3})][g]{^if($field_3728){$field_3725}$match.1^field_3728.inc(1)}]
}{
	$field_3733[$field_3731]
}

$result[^if($field_3729 < 0){-}$field_3733^if($field_3727 > 0){^if(def $field_3726){$field_3726}{,}^field_3732.left($field_3727)$field_3736($field_3727-^if(def $field_3732)($field_3734)(0))^if($field_3736 > 0){$field_3737[0]^field_3737.format[%0${field_3736}d]}}]
