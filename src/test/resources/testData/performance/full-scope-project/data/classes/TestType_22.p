@CLASS
TestType_22

@OPTIONS
locals

@auto[]
$self.field_23[
	$.field_24[https://test.com]
	$.field_25[field_26]
]

@create[field_23]
^if($field_23 is 'hash'){^self.field_23.add[$field_23]}

@field_27[field_24;data]
$field_28[
	$.field_29[^field_30:string[$data]]
	$.field_31[TestType_32]
]
$result[^self.field_33[$field_24;$field_28]]

@update[field_24;data]
$result[^self.field_27[$field_24;$data]]


@field_34[field_24;data]
$field_28[
	$.field_29[^field_30:string[$data]]
	$.field_34(1)
]
$result[^self.field_33[$field_24;$field_28]]


@add[field_24;data]
$result[^self.field_34[$field_24;$data]]


@delete[field_24;data]
$field_28[
	$.field_29[^field_30:string[$data]]
	$.field_31[DELETE]
]
$result[^self.field_33[$field_24;$field_28]]

@field_33[field_24;field_35;field_36]
$field_37[
	$.field_38(0)
	$.field_39(10)
	$.field_40[
		$.[TestType_41][$self.field_23.field_25]
		$.[TestType_42][application/json^; charset=utf-8]
	]
]

^field_37.add[$field_35]
$field_37.field_24[^self.field_23.field_24.trim[end;/]/^field_24.trim[field_43;/]]


$f[^curl:load[$field_37]]

^if(def $field_36){
	$result[$f]
	^return[$result]
}

^try{
	$data[^json:parse[^taint[as-is][$f.text]]]
}{
	^field_44[
		$.TestType_45[
			$.field_37[$field_37]
			$.status[$f.status]
			$.text[$f.text]
			$.field_46[$field_46]
		]
	]
}

# Тестовый комментарий
$result[$data]
